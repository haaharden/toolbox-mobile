package com.self.toolbox

import java.io.*
import java.nio.ByteBuffer
import java.security.KeyPairGenerator
import java.time.*
import java.util.zip.ZipFile
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RecordingTest {
    @get:Rule val dir = TemporaryFolder()
    private val monday = ZonedDateTime.parse("2026-12-28T09:00:00+08:00[Asia/Shanghai]")
    private val start = ClipStart.create("session",monday.toInstant().toEpochMilli(),12000,monday.zone)
    private val entry = ArchiveEntry(start.id,start.day,start.startMs,CLIP_MS,false,emptyList())

    @Test fun officeHoursAreLocalHalfOpenAndRespectTodayOff() {
        assertEquals("2026-12-28",start.day)
        assertTrue(clipName.matches(start.id)); assertTrue(start.id.contains("_090000_000+0800_"))
        val plan = RecordingPlan(true)
        assertEquals(monday.plusHours(3).toInstant().toEpochMilli(),plan.stopAt(monday))
        assertEquals(0L,plan.stopAt(monday.plusHours(3)))
        assertTrue(plan.stopAt(monday.plusHours(5))>0L)
        assertEquals(0L,plan.copy(skip=start.day).stopAt(monday))
        assertEquals(0L,plan.stopAt(monday.plusDays(5)))
        assertEquals(0L,plan.copy(enabled=false).stopAt(monday))
        assertThrows(IllegalArgumentException::class.java) { plan.copy(windows=listOf(RecordingWindow(10,50), RecordingWindow(20,40))) }
        assertFalse(inArchiveWindow(7)); assertFalse(inArchiveWindow(20)); assertTrue(inArchiveWindow(21)); assertTrue(inArchiveWindow(6))
    }
    @Test fun recoverOnlyCompleteAccessUnitsEvenWhenLastWriteIsTruncated() {
        val data = ByteArray(420) { it.toByte() }
        val buf = ByteArrayOutputStream()
        val scratch = ByteArray(8192)
        repeat(3) { AdtsJournal.write(buf,ByteBuffer.wrap(data),scratch) }
        val bytes = buf.toByteArray()
        for (cut in 1..427) {
            var frames = 0
            val length = AdtsJournal.scan(ByteArrayInputStream(bytes,0,bytes.size-cut)) { frame,n,ms ->
                assertEquals(FRAME_MS*frames++,ms); assertArrayEquals(data,frame.copyOf(n))
            }
            assertEquals(128L,length); assertEquals(2,frames)
        }
        bytes[1]=0
        assertThrows(IllegalArgumentException::class.java) { AdtsJournal.scan(bytes.inputStream()) { _,_,_ -> } }
        assertEquals(0L,CLIP_MS%FRAME_MS)
    }
    @Test fun signedRoundTripRejectsChangedPayloadAndAudio() {
        val file = dir.newFile("${start.id}.m4a").apply { writeBytes(ByteArray(3003) { it.toByte() }) }
        val payload = ClipPayload(start,CLIP_MS,file.recordingHash(),file.length(),"rotation",listOf(-12,-70))
        val signed = SignedClip.sign(payload,KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair())
        assertEquals(payload,signed.checked())
        assertThrows(IllegalArgumentException::class.java) { signed.copy(payload=signed.payload+" ").checked() }
        dir.newFile("${start.id}.meta.json").writeText(wire.encodeToString(signed))
        val packet = dir.newFile("audio.zip")
        exportRecordings(packet.outputStream(), listOf(entry)) { file }
        ZipFile(packet).use { assertNotNull(it.getEntry("${start.day}/${start.id}.m4a")) }
        val restore = dir.newFile("restored")
        val item = RemoteArchive("verified",start.id,packet.recordingHash(),packet.length(),false)
        val (index,recovered) = restoreArchive(packet,item,restore)
        assertEquals(entry,index); assertEquals(payload,recovered.checked()); assertEquals(file.recordingHash(),restore.recordingHash())
        assertThrows(CloudCorruption::class.java) { restoreArchive(packet,item.copy(sha="0".repeat(64)),restore) }
        file.appendText("x")
        assertThrows(IllegalArgumentException::class.java) { exportRecordings(ByteArrayOutputStream(),listOf(entry)) { file } }
    }
    @Test fun resumedUploadUsesOnlyAcknowledgedBytesAndChecksThePrivateReceipt() {
        val file = dir.newFile("upload.zip").apply { writeBytes(ByteArray(307201){it.toByte()}) }
        val hash = file.recordingHash()
        val session = "https://www.googleapis.com/upload/drive/v3/files?upload_id=test"
        var received = 0L
        var checks = 0
        val doc = buildJsonObject {
            put("name","${entry.id}.zip"); put("mimeType","application/zip"); put("id","uploaded")
            put("sha256Checksum",hash);put("size",file.length().toString())
            putJsonObject("appProperties") { put("sha",hash);put("tb","rec1.${entry.id}");put("pin","0") }
        }
        val http = Drive.client().newBuilder().addInterceptor { chain ->
            val req = chain.request()
            assertEquals("www.googleapis.com",req.url.host)
            val response = Response.Builder().request(req).message("").protocol(Protocol.HTTP_1_1).code(200)
            val body = when {
                req.url.encodedPath=="/drive/v3/files" -> "{\"files\":[]}"
                req.url.encodedPath=="/drive/v3/files/uploaded" -> doc.toString()
                req.header("Content-Range")=="bytes */307201" -> {
                    response.code(308).header("Range","bytes=0-262143"); ""
                }
                else -> {
                    assertEquals("bytes 262144-307200/307201",req.header("Content-Range"))
                    val b=Buffer(); req.body!!.writeTo(b); received=b.size
                    assertArrayEquals(file.readBytes().copyOfRange(262144,307201), b.readByteArray())
                    doc.toString()
                }
            }
            response.body(body.toResponseBody()).build()
        }.build()
        val remote=RecordingRemote("test",http,{},"private") { checks++ }
        assertThrows(CloudCorruption::class.java) { remote.upload(entry,file,"https://example.invalid/?upload_id=test",{},4096) }
        val item=remote.upload(entry,file,session,{},4096)
        assertEquals(45057L,received); assertEquals(hash,item.sha); assertEquals(2,checks)
        assertThrows(CloudCorruption::class.java) { remote.confirm(RecordingRow(entry.id,0,0,"",0,false,"abc",item.fileId,"wrong","")) }
    }
}
