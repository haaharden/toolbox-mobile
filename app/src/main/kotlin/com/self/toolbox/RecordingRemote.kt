package com.self.toolbox

import java.io.File
import java.io.RandomAccessFile
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink

internal data class RemoteArchive(val fileId: String, val id: String, val sha: String, val bytes: Long, val locked: Boolean)
private const val API = "https://www.googleapis.com/drive/v3"
private const val UPLOAD = "https://www.googleapis.com/upload/drive/v3/files"
private const val FIELDS = "id,name,mimeType,parents,ownedByMe,shared,trashed,capabilities(canEdit),appProperties,sha256Checksum,size"
private val safeId = Regex("[a-zA-Z0-9_-]+")
private val safeHash = Regex("[0-9a-f]{64}")
private val jsonType = "application/json; charset=utf-8".toMediaType()
private const val ZIP_TYPE = "application/zip"
internal const val MAX_ARCHIVE = 20_000_000L

/** Binary uploads use private, stable IDs, a bounded read buffer and Drive's acknowledged byte offset.
 * Never pass the auth header to an arbitrary persisted Location or follow server redirects. */
internal class RecordingRemote(private val token: String, private val client: OkHttpClient,
    private val guard: () -> Unit, private val folder: String, private val verifyParent: (JsonObject) -> Unit) {
    init { verify(safeId.matches(folder)) }
    private fun request(url: String) = Request.Builder().url(url).header("Authorization","Bearer $token")
    private fun <T> execute(builder: Request.Builder, allowed: Set<Int> = emptySet(), consume: (Response) -> T): T {
        guard()
        client.newCall(builder.build()).execute().use { response ->
            guard()
            if (!response.isSuccessful && response.code !in allowed) throw httpIssue(response.code,response.peekBody(8192).bytes())
            return consume(response).also { guard() }
        }
    }
    private fun metadata(doc: JsonObject): RemoteArchive {
        verifyParent(doc)
        val prop = doc.getValue("appProperties").jsonObject
        val key = prop.str("tb")
        val id = key.removePrefix("rec1.")
        verify(key.startsWith("rec1.") && clipName.matches(id) && doc.str("mimeType")==ZIP_TYPE && doc.str("name")=="$id.zip")
        val file = RemoteArchive(doc.str("id"),id,doc.str("sha256Checksum"),doc.str("size").toLong(),prop.str("pin")!="0")
        verify(safeId.matches(file.fileId) && safeHash.matches(file.sha) && file.sha==prop.str("sha") && file.bytes in 1..MAX_ARCHIVE)
        return file
    }
    private fun list(filter: String, visit: (RemoteArchive) -> Unit) {
        val seen = mutableSetOf<String>()
        var next: String? = null
        do {
            val url = "$API/files".toHttpUrl().newBuilder()
                .addQueryParameter("q","'$folder' in parents and trashed=false$filter")
                .addQueryParameter("spaces","drive").addQueryParameter("pageSize","500")
                .addQueryParameter("fields","incompleteSearch,nextPageToken,files($FIELDS)")
            next?.let { verify(seen.add(it)); url.addQueryParameter("pageToken",it) }
            val data = execute(request(url.build().toString())) { json(it.body!!.bytes()) }
            verify(data["incompleteSearch"]!=JsonPrimitive(true))
            data.getValue("files").jsonArray.forEach { visit(metadata(it.jsonObject)) }
            next = data["nextPageToken"]?.jsonPrimitive?.content
        } while(next != null)
    }
    fun day(date: String): List<RemoteArchive> = buildList {
        require(date.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")))
        list(" and appProperties has { key='day' and value='$date' }") { add(it) }
        verify(distinctBy { it.id }.size == size)
    }
    fun usage(): Long {
        var total = 0L
        list("") { total = Math.addExact(total,it.bytes) }
        return total
    }
    fun driveUsage(): Long = execute(request("$API/about?fields=storageQuota(usageInDrive)")) {
        json(it.body!!.bytes()).getValue("storageQuota").jsonObject.str("usageInDrive").toLong()
    }
    fun checkFile(fileId: String): RemoteArchive {
        verify(safeId.matches(fileId))
        return execute(request("$API/files/$fileId?fields=$FIELDS")) { metadata(json(it.body!!.bytes())) }.also { verify(it.fileId == fileId) }
    }
    fun confirm(row: RecordingRow): RemoteArchive = checkFile(row.remote).also { verify(it.id == row.id && it.sha == row.digest) }
    fun trash(row: RecordingRow) {
        verify(!row.locked && safeId.matches(row.remote))
        val url = "$API/files/${row.remote}?fields=$FIELDS"
        val etag = execute(request(url)) { response ->
            val item = metadata(json(response.body!!.bytes()))
            verify(item.id==row.id && item.fileId==row.remote && item.sha==row.digest && !item.locked)
            response.header("ETag")?.takeIf { it.isNotBlank() } ?: throw CloudCorruption()
        }
        execute(request("$API/files/${row.remote}?fields=id,trashed").header("If-Match",etag)
            .patch("{\"trashed\":true}".toRequestBody(jsonType))) {
            val result = json(it.body!!.bytes())
            verify(result.str("id")==row.remote && result["trashed"]==JsonPrimitive(true))
        }
    }
    fun download(item: RemoteArchive, file: File) {
        verify(checkFile(item.fileId) == item)
        execute(request("$API/files/${item.fileId}?alt=media")) { response ->
            val input = response.body!!.byteStream()
            file.outputStream().use { out ->
                val buffer = ByteArray(65536)
                var count = 0L
                while(true) {
                    guard()
                    val n = input.read(buffer)
                    if(n<0) break
                    count += n; verify(count<=item.bytes)
                    out.write(buffer,0,n)
                }
                verify(count==item.bytes)
            }
        }
        verify(file.recordingHash()==item.sha)
    }
    fun upload(entry: ArchiveEntry, file: File, resume: String, remember: (String) -> Unit, kbps: Int): RemoteArchive {
        val total = file.length()
        val sha = file.recordingHash()
        require(clipName.matches(entry.id) && total in 1..MAX_ARCHIVE && kbps in 64..4096)
        val key = "rec1.${entry.id}"
        val found = mutableListOf<RemoteArchive>()
        list(" and (appProperties has { key='tb' and value='$key' } or name='${entry.id}.zip')") { found.add(it) }
        if (found.isNotEmpty()) {
            verify(found.size == 1)
            return verified(found.single(),entry.id,sha,total)
        }
        var session = resume
        var offset = 0L
        var probe = session.isNotEmpty()
        var stalls = 0
        while (true) {
            if (session.isEmpty()) {
                val meta = buildJsonObject {
                    put("name","${entry.id}.zip"); put("mimeType",ZIP_TYPE); putJsonArray("parents") { add(folder) }
                    putJsonObject("appProperties") {
                        put("tb",key); put("day",entry.day); put("pin",if(entry.protected) "1" else "0"); put("sha",sha)
                    }
                }
                session = execute(request("$UPLOAD?uploadType=resumable&fields=$FIELDS")
                    .header("X-Upload-Content-Type",ZIP_TYPE).header("X-Upload-Content-Length",total.toString())
                    .post(meta.toString().toRequestBody(jsonType))) { it.header("Location") ?: throw CloudCorruption() }
                safeSession(session); remember(session)
            }
            safeSession(session)
            val n = if(probe) 0L else minOf(total-offset,1_048_576)
            val range = if(n==0L) "bytes */$total" else "bytes $offset-${offset+n-1}/$total"
            val put = request(session).header("Content-Range",range).put(object : RequestBody() {
                override fun contentType() = ZIP_TYPE.toMediaType()
                override fun contentLength() = n
                override fun isOneShot() = true
                override fun writeTo(sink: BufferedSink) {
                    val start = System.nanoTime()
                    RandomAccessFile(file,"r").use { input ->
                        input.seek(offset)
                        val buf = ByteArray(16384)
                        var sent = 0L
                        while (sent<n) {
                            val count = minOf(buf.size.toLong(),n-sent).toInt()
                            input.readFully(buf,0,count); sent += count
                            val wait = sent*1000/(kbps*1024) - (System.nanoTime()-start)/1_000_000
                            if (wait>0) Thread.sleep(wait)
                            guard(); sink.write(buf,0,count)
                        }
                    }
                }
            })
            val done = execute(put,setOf(308,404,410)) { r ->
                when (r.code) {
                    404,410 -> { remember(""); throw DriveIssue("续传会话已过期，将重新检查归档",true) }
                    308 -> {
                        val acknowledged = r.header("Range")?.let { raw ->
                            val last = Regex("bytes=0-([0-9]+)").matchEntire(raw)?.groupValues?.get(1) ?: throw CloudCorruption()
                            last.toLong()+1
                        } ?: 0L
                        verify(acknowledged in offset until total && (probe || acknowledged<=offset+n))
                        if (!probe && acknowledged==offset && ++stalls>2) throw DriveIssue("云盘上传停滞",true)
                        offset = acknowledged; probe = false
                        null
                    }
                    else -> metadata(json(r.body!!.bytes()))
                }
            }
            if (done != null) return verified(checkFile(done.fileId),entry.id,sha,total)
        }
    }
    private fun safeSession(url: String) {
        val parsed = url.toHttpUrl()
        verify(parsed.isHttps && parsed.host=="www.googleapis.com" && parsed.port==443 && parsed.username.isEmpty() &&
            parsed.password.isEmpty() && parsed.encodedPath=="/upload/drive/v3/files" && !parsed.queryParameter("upload_id").isNullOrBlank())
    }
    private fun verified(remote: RemoteArchive, id: String, sha: String, bytes: Long): RemoteArchive {
        verify(remote.id==id && remote.sha==sha && remote.bytes==bytes)
        return remote
    }
}
