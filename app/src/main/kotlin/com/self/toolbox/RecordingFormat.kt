package com.self.toolbox

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.*
import java.nio.ByteBuffer
import java.security.*
import java.security.spec.X509EncodedKeySpec
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal const val SAMPLE_RATE = 16_000
internal const val FRAME_MS = 64L // 1024 AAC-LC samples at 16 kHz
internal const val CLIP_MS = 600_000L
internal const val CACHE_LIMIT = 50_000_000_000L
internal const val ARCHIVE_LIMIT = 1_000_000_000_000L
internal const val RESERVE = 1_000_000_000L
internal val clipName = Regex("[0-9]{8}_[0-9]{6}_[0-9]{3}[+-][0-9]{4}_[0-9a-f]{16}")

@Serializable internal data class RecordingWindow(val start: Int, val end: Int) {
    init { require(start in 0..1439 && end in start + 1..1440) }
}

@Serializable internal data class RecordingPlan(
    val enabled: Boolean = false,
    val days: Set<Int> = (1..5).toSet(),
    val windows: List<RecordingWindow> = listOf(RecordingWindow(525,720), RecordingWindow(810,1110)),
    val skip: String = "",
) {
    init {
        require(days.isNotEmpty() && days.all { it in 1..7 } && windows.isNotEmpty())
        require(windows.zipWithNext().all { (a,b) -> a.end <= b.start })
    }
    fun intervals(now: ZonedDateTime): List<Pair<Long, Long>> = if (!enabled) emptyList() else (0L..8L).flatMap { offset ->
        val day = now.toLocalDate().plusDays(offset)
        if (day.dayOfWeek.value !in days || day.toString() == skip) emptyList() else windows.map { range ->
            fun at(min: Int) = day.atStartOfDay().plusMinutes(min.toLong()).atZone(now.zone).toInstant().toEpochMilli()
            at(range.start) to at(range.end)
        }
    }
    fun stopAt(now: ZonedDateTime): Long = intervals(now).firstOrNull { (a,b) -> now.toInstant().toEpochMilli() in a until b }?.second ?: 0
}

@Serializable internal data class ClipStart(
    val session: String, val startMs: Long, val elapsedMs: Long, val zone: String, val id: String,
) {
    val day get() = id.substring(0,4) + "-" + id.substring(4,6) + "-" + id.substring(6,8)
    companion object {
        fun create(session: String, wall: Long, elapsed: Long, zone: ZoneId = ZoneId.systemDefault()): ClipStart {
            val time = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSSxx", java.util.Locale.ROOT).format(Instant.ofEpochMilli(wall).atZone(zone))
            return ClipStart(session, wall, elapsed, zone.id, time + "_" + UUID.randomUUID().toString().replace("-", "").take(16))
        }
    }
}

@Serializable internal data class ClipPayload(
    val start: ClipStart, val durationMs: Long, val audioSha256: String, val bytes: Long,
    val reason: String, val peakDb10s: List<Int>, val version: Int = 1,
    val format: String = "AAC-LC/16000/mono", val targetBps: Int = 48000,
)

/** The literal UTF-8 payload is signed, not a re-serialization by each reader. */
@Serializable internal data class SignedClip(val payload: String, val publicKey: String, val signature: String) {
    fun checked(): ClipPayload {
        val decoder = Base64.getDecoder()
        val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(decoder.decode(publicKey)))
        require(Signature.getInstance("SHA256withECDSA").run {
            initVerify(key); update(payload.toByteArray()); verify(decoder.decode(signature))
        })
        return wire.decodeFromString<ClipPayload>(payload).also {
            require(it.version == 1 && clipName.matches(it.start.id) && it.bytes in 1..16_000_000 && it.durationMs in 1..CLIP_MS)
        }
    }
    companion object {
        fun sign(clip: ClipPayload, keys: KeyPair): SignedClip {
            val payload = wire.encodeToString(clip)
            val encoder = Base64.getEncoder()
            val signature = Signature.getInstance("SHA256withECDSA").run {
                initSign(keys.private); update(payload.toByteArray()); sign()
            }
            return SignedClip(payload, encoder.encodeToString(keys.public.encoded), encoder.encodeToString(signature))
        }
    }
}

internal fun File.recordingHash(): String {
    val md = MessageDigest.getInstance("SHA-256")
    inputStream().use { stream ->
        val buffer = ByteArray(65536)
        while (true) {
            val n = stream.read(buffer)
            if (n < 0) break
            md.update(buffer, 0, n)
        }
    }
    return md.digest().joinToString("") { "%02x".format(it) }
}

/** Journal one independently delimited AAC access unit at a time. An incomplete final frame is never muxed. */
internal object AdtsJournal {
    fun write(out: OutputStream, buffer: ByteBuffer, scratch: ByteArray) {
        val n = buffer.remaining() + 7
        require(n in 8..8191)
        scratch[0] = 0xff.toByte(); scratch[1] = 0xf1.toByte()
        scratch[2] = 0x60 // AAC-LC, sample rate index 8, mono
        scratch[3] = (0x40 or (n shr 11)).toByte()
        scratch[4] = (n shr 3).toByte(); scratch[5] = ((n shl 5) or 31).toByte(); scratch[6] = 0xfc.toByte()
        buffer.get(scratch, 7, n - 7)
        out.write(scratch, 0, n)
    }
    fun scan(input: InputStream, sink: (ByteArray, Int, Long) -> Unit): Long {
        val reader = DataInputStream(input)
        val buf = ByteArray(8192)
        var timestamp = 0L
        while (true) {
            val n = try {
                reader.readFully(buf, 0, 7)
                require(buf[0].toInt() == -1 && buf[1].toInt() == -15 && buf[2].toInt() == 96 && buf[3].toInt() and 252 == 64)
                val count = ((buf[3].toInt() and 3) shl 11) + ((buf[4].toInt() and 255) shl 3) + ((buf[5].toInt() and 255) shr 5) - 7
                require(count > 0 && timestamp < CLIP_MS)
                reader.readFully(buf, 0, count)
                count
            } catch (_: EOFException) { break }
            sink(buf, n, timestamp)
            timestamp += FRAME_MS
        }
        return timestamp
    }
}

@Serializable internal data class RecordingEvent(val atMs: Long, val type: String, val detail: String)
@Serializable internal data class ArchiveEntry(val id: String, val day: String, val startMs: Long, val durationMs: Long,
    val protected: Boolean, val events: List<RecordingEvent>)

internal fun exportRecordings(output: OutputStream, entries: List<ArchiveEntry>, locate: (String) -> File) {
    require(entries.isNotEmpty())
    ZipOutputStream(output.buffered()).use { zip ->
        zip.setLevel(0)
        fun entry(name: String, write: () -> Unit) {
            zip.putNextEntry(ZipEntry(name).apply { time = 1_600_000_000_000 })
            write()
            zip.closeEntry()
        }
        entry("index.json") { zip.write(wire.encodeToString(entries).toByteArray()) }
        entries.forEach { e ->
            val audio = locate(e.id)
            val meta = File(audio.parentFile, e.id + ".meta.json")
            val payload = wire.decodeFromString<SignedClip>(meta.readText()).checked()
            require(e.id == payload.start.id && e.startMs == payload.start.startMs && e.durationMs == payload.durationMs &&
                e.day == payload.start.day && audio.length() == payload.bytes && audio.recordingHash() == payload.audioSha256)
            listOf(audio, meta).forEach { file ->
                entry("${e.day}/${file.name}") { file.inputStream().use { it.copyTo(zip, 65536) } }
            }
        }
    }
}
