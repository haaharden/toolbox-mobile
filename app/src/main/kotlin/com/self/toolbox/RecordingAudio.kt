package com.self.toolbox

import android.annotation.SuppressLint
import android.content.Context
import android.media.*
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.serialization.encodeToString
import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.*
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.*

private fun signingKey(): KeyPair {
    val alias = "toolbox.recording.v1"
    val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    val key = keyStore.getKey(alias,null) as? PrivateKey
    if (key != null) return KeyPair(keyStore.getCertificate(alias).publicKey, key)
    return KeyPairGenerator.getInstance("EC", "AndroidKeyStore").run {
        initialize(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
            .setDigests(KeyProperties.DIGEST_SHA256).build())
        generateKeyPair()
    }
}

internal fun aacFormat() = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC,SAMPLE_RATE,1).apply {
    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
    setInteger(MediaFormat.KEY_BIT_RATE, 48000)
    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 4096)
}

/** Convert the journal to ordinary seekable M4A without decoding or changing any access unit. */
private fun mux(part: File, dest: File): Long {
    val tmp = File(dest.parentFile,"${dest.name}.tmp")
    val muxer = MediaMuxer(tmp.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    val duration: Long
    try {
        val track = muxer.addTrack(aacFormat().apply {
            setByteBuffer("csd-0", ByteBuffer.wrap(byteArrayOf(0x14,0x08))) // AudioSpecificConfig 2 / 8 / 1
        })
        muxer.start()
        val data = ByteBuffer.allocateDirect(8192)
        val info = MediaCodec.BufferInfo()
        duration = part.inputStream().buffered().use { input ->
            AdtsJournal.scan(input) { buf, n, ms ->
                data.clear(); data.put(buf,0,n); data.flip()
                info.set(0,n,ms*1000,MediaCodec.BUFFER_FLAG_KEY_FRAME)
                muxer.writeSampleData(track,data,info)
            }
        }
        require(duration > 0)
        info.set(0,0,duration*1000,MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        muxer.writeSampleData(track,data,info)
        muxer.stop()
    } finally { muxer.release() }
    RandomAccessFile(tmp,"rw").use { it.fd.sync() }
    check(!dest.exists())
    Files.move(tmp.toPath(),dest.toPath(),StandardCopyOption.ATOMIC_MOVE)
    return duration
}

/** Publish in order: M4A -> signed metadata -> SQLite row -> retire journal. A crash at any
 * boundary is replayed idempotently. The capture loop never waits for the previous file's muxer. */
internal class RecordingSealer(private val store: RecordingStore) : AutoCloseable {
    private val executor = Executors.newSingleThreadExecutor()
    @Volatile var failed = false
        private set
    fun recover() {
        val dir = store.spool.apply { mkdirs() }
        for (draft in dir.listFiles().orEmpty().filter { it.extension == "draft" }) {
            try {
                val start = wire.decodeFromString<ClipStart>(draft.readText())
                require(clipName.matches(start.id) && draft.nameWithoutExtension == start.id)
                val part = File(dir,"${start.id}.part")
                if (part.length() == 0L && !store.audio(start.id).exists()) {
                    part.delete(); draft.delete(); store.log("empty","上次中断时没有完整音频帧")
                } else seal(start,"recovered",emptyList())
            } catch (_: Exception) {
                store.log("repair_failed", "部分残片尚未恢复，保留原文件")
                store.set("repair", "存在未恢复的录音残片，已保留，重进录音页可重试")
            }
        }
        if (dir.listFiles().orEmpty().none { it.extension == "draft" }) store.set("repair", "")
    }
    fun submit(start: ClipStart, reason: String, peaks: List<Int>) {
        executor.execute {
            try { seal(start,reason,peaks) } catch (_: Exception) {
                failed = true
                store.log("seal_failed", "封装失败，保留残片")
            }
        }
    }
    private fun seal(start: ClipStart, reason: String, peaks: List<Int>) {
        val part = File(store.spool,"${start.id}.part")
        val audio = store.audio(start.id)
        val meta = store.meta(start.id)
        audio.parentFile!!.mkdirs()
        if (!meta.exists()) {
            val duration = if (!audio.exists()) mux(part,audio) else part.inputStream().buffered().use { AdtsJournal.scan(it) { _,_,_ -> } }
            val clip = ClipPayload(start,duration,audio.recordingHash(),audio.length(),reason,peaks)
            meta.atomic(wire.encodeToString(SignedClip.sign(clip, signingKey())))
        }
        val clip = wire.decodeFromString<SignedClip>(meta.readText()).checked()
        check(clip.start == start && audio.recordingHash() == clip.audioSha256)
        store.register(clip)
        part.delete(); File(store.spool,"${start.id}.draft").delete()
    }
    override fun close() {
        executor.shutdown()
        check(executor.awaitTermination(30,TimeUnit.SECONDS) && !failed)
    }
}

private class JournalWriter(private val store: RecordingStore, private val sealer: RecordingSealer,
                            private var start: ClipStart) {
    private val scratch = ByteArray(8192)
    private var file: FileOutputStream? = null
    private var out: BufferedOutputStream? = null
    private var ms = 0L
    private var synced = 0L
    private val peaks = mutableListOf<Int>()
    private var bucketPeak = -96
    fun append(buffer: ByteBuffer, db: Int) {
        if (out == null) {
            File(store.spool,"${start.id}.draft").atomic(wire.encodeToString(start))
            file = File(store.spool,"${start.id}.part").outputStream()
            out = file!!.buffered(32768)
        }
        val bucket = (ms/10000).toInt()
        if (bucket >= peaks.size) { peaks.add(db); bucketPeak = db }
        else if (db>bucketPeak) { peaks[bucket] = db; bucketPeak = db }
        AdtsJournal.write(out!!,buffer,scratch)
        ms += FRAME_MS
        if (ms >= CLIP_MS) {
            finish("rotation")
            start = ClipStart.create(start.session,start.startMs+ms,start.elapsedMs+ms)
            ms = 0; synced = 0; peaks.clear()
        } else if (ms-synced >= 4000 || synced == 0L) {
            out!!.flush(); file!!.fd.sync(); synced = ms
        }
    }
    fun finish(reason: String) {
        val stream = out ?: return
        out = null
        stream.use { it.flush(); file!!.fd.sync() }
        sealer.submit(start,reason,peaks.toList())
    }
}

internal class RecordingInterrupted(val why: String) : Exception(why)
internal class RecordingFailure(val hint: String) : Exception(hint)
internal fun AudioManager.inCall() = mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION

/** One continuous AudioRecord + encoder across rotations. Reopen only on an actual interruption. */
@SuppressLint("MissingPermission")
internal fun capture(ctx: Context, store: RecordingStore, sealer: RecordingSealer, session: String,
                     control: () -> String?, progress: (Int) -> Unit): String {
    val manager = ctx.getSystemService(AudioManager::class.java)
    val minSize = AudioRecord.getMinBufferSize(SAMPLE_RATE,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT)
    check(minSize>0)
    val mic = AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.MIC)
        .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
        .setBufferSizeInBytes(max(minSize*2, 96_000)).build()
    val muted = java.util.concurrent.atomic.AtomicBoolean()
    val callback = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
            muted.set(configs.any { it.clientAudioSessionId == mic.audioSessionId && it.isClientSilenced })
        }
    }
    var reason = "interrupted"
    var writer: JournalWriter? = null
    var encoder: MediaCodec? = null
    try {
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        encoder = codec
        codec.configure(aacFormat(),null,null,MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val info = MediaCodec.BufferInfo()
        mic.registerAudioRecordingCallback(ctx.mainExecutor,callback)
        mic.startRecording()
        check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING)
        val start = ClipStart.create(session,System.currentTimeMillis(),SystemClock.elapsedRealtime())
        // Audio policy can report silencing just after startRecording. Retain
        // these first samples in AudioRecord's 3 s buffer until policy settles.
        Thread.sleep(120)
        val journal = JournalWriter(store,sealer,start)
        writer = journal
        var lastOutput = start.elapsedMs
        var inspect = 0L
        var route: Int? = null
        var inputUs = 0L
        var eosAt = 0L
        var sent = false
        var requested: String? = null
        val previousDay = java.time.LocalDate.now()
        var db = -96
        var lastPeak = 0
        var lastSample = start.elapsedMs
        var lastSignal = start.elapsedMs
        var zeroWarning = false
        val samples = ByteBuffer.allocateDirect(2048).order(ByteOrder.nativeOrder())
        var heldIndex = -1
        while (true) {
            val now = SystemClock.elapsedRealtime()
            if (sealer.failed) throw RecordingFailure("录音封装失败，已保留残片")
            if (requested == null) requested = control()
            if (requested == null && now>=inspect) {
                inspect = now + 350
                val current = mic.routedDevice
                if (route != current?.id) {
                    route = current?.id
                    store.log("route","音频输入类型 ${current?.type ?: 0}")
                }
                if (manager.inCall() || manager.isMicrophoneMute || muted.get() || mic.activeRecordingConfiguration?.isClientSilenced == true)
                    requested = "occupied"
                else if (abs((System.currentTimeMillis()-start.startMs) - (now-start.elapsedMs))>2000 ||
                    start.zone != java.time.ZoneId.systemDefault().id || previousDay != java.time.LocalDate.now()) requested = "clock"
                else if (store.root.usableSpace < RESERVE) requested = "full"
                else if (now-lastOutput > 5000) throw RecordingInterrupted("stall")
                else if (now-start.elapsedMs - inputUs/1000 > 3000L) requested = "overrun"
            }
            if (requested != null && eosAt == 0L) {
                reason = requested
                mic.stop()
                // Some AAC codecs emit two priming frames even for an empty
                // stream. A rejected microphone probe is a gap, not a clip.
                if (inputUs == 0L) return reason
                eosAt = now
            }
            if (eosAt != 0L && now-eosAt>2500) throw RecordingInterrupted("drain")
            if (heldIndex < 0 && !sent) heldIndex = codec.dequeueInputBuffer(5000)
            if (heldIndex >= 0) {
                val target = checkNotNull(codec.getInputBuffer(heldIndex)).apply { clear() }
                if (requested == null) {
                    samples.clear()
                    val n = mic.read(samples,min(target.remaining(),samples.capacity()),AudioRecord.READ_NON_BLOCKING)
                    if (n < 0) throw RecordingInterrupted("read")
                    if (n > 0) {
                        samples.limit(n)
                        var peak = 0
                        for(i in 0 until n step 2) peak = max(peak,abs(samples.getShort(i).toInt()))
                        if (peak>0) {
                            lastSignal = now
                            if (zeroWarning) { store.log("signal","音频输入已不再全零"); zeroWarning=false }
                        } else if (now-lastSignal >= 30000 && !zeroWarning) {
                            zeroWarning = true
                            store.log("zero","连续 30 秒输入全零，原样保留")
                            ctx.recordWarning("连续 30 秒输入全零，仍在录制，请检查麦克风")
                        }
                        lastPeak = max(lastPeak,peak)
                        db = if (peak == 0) -96 else (20*log10(peak/32768.0)).roundToInt()
                        target.put(samples)
                        codec.queueInputBuffer(heldIndex,0,n,inputUs,0)
                        inputUs += (n/2)*1000000L/SAMPLE_RATE
                        heldIndex = -1
                    }
                } else {
                    codec.queueInputBuffer(heldIndex,0,0,inputUs,MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    heldIndex = -1
                    sent = true
                }
            }
            while (true) {
                val slot = codec.dequeueOutputBuffer(info, if(requested == null) 0 else 5000)
                if (slot < 0) break
                try {
                    if (info.size>0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        val buffer = checkNotNull(codec.getOutputBuffer(slot))
                        buffer.position(info.offset); buffer.limit(info.offset+info.size)
                        journal.append(buffer,db)
                        lastOutput = now
                        if (now-lastSample >= 150) {
                            progress(lastPeak); lastPeak = 0; lastSample = now
                        }
                    }
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return requested ?: "stall"
                } finally { codec.releaseOutputBuffer(slot,false) }
            }
            if (heldIndex>=0 && requested==null) Thread.sleep(50)
        }
    } finally {
        runCatching { mic.unregisterAudioRecordingCallback(callback) }
        runCatching { mic.release() }
        runCatching { encoder?.release() }
        writer?.finish(reason)
    }
}
