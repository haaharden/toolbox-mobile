package com.self.toolbox

import android.content.Context
import android.net.*
import android.os.BatteryManager
import android.os.SystemClock
import androidx.work.*
import java.io.File
import java.time.LocalTime
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString

internal fun Context.backupWifi(): Boolean {
    val cm = getSystemService(ConnectivityManager::class.java)
    val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
    return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}

internal fun inArchiveWindow(hour: Int) = hour >= 21 || hour < 7

/** Restore a single private backup. Never extract user-controlled paths or overwrite a different original. */
internal fun restoreArchive(zipFile: File, remote: RemoteArchive, output: File): Pair<ArchiveEntry,SignedClip> {
    verify(zipFile.length()==remote.bytes && remote.bytes in 1..MAX_ARCHIVE && zipFile.recordingHash()==remote.sha)
    return ZipFile(zipFile).use { zip ->
        verify(zip.size()==3)
        fun read(name: String): String {
            val item = zip.getEntry(name) ?: throw CloudCorruption()
            verify(item.size in 1..524288)
            return zip.getInputStream(item).bufferedReader().use { it.readText() }
        }
        val index = wire.decodeFromString<List<ArchiveEntry>>(read("index.json")).single()
        verify(index.id==remote.id && clipName.matches(index.id))
        val base = "${index.day}/${index.id}"
        val signed = wire.decodeFromString<SignedClip>(read("$base.meta.json"))
        val p = signed.checked()
        verify(index.id==p.start.id && index.day==p.start.day && index.startMs==p.start.startMs && index.durationMs==p.durationMs)
        val audio = zip.getEntry("$base.m4a") ?: throw CloudCorruption()
        verify(audio.size==p.bytes)
        output.outputStream().use { out ->
            zip.getInputStream(audio).use { input ->
                val buffer = ByteArray(65536)
                var count = 0L
                while(true) {
                    val n = input.read(buffer)
                    if (n<0) break
                    count += n; verify(count<=p.bytes)
                    out.write(buffer,0,n)
                }
            }
            out.fd.sync()
        }
        verify(output.length()==p.bytes && output.recordingHash()==p.audioSha256)
        index to signed
    }
}

/** The job is deliberately not a long-running dataSync foreground service. Yield after a short
 * bounded batch, with per-file receipts and a resumable server cursor retained across restarts. */
class RecordingBackup(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx,params) {
    private val app = applicationContext as ToolboxApplication
    private val store get() = app.recordings
    private val manual = inputData.getBoolean("now",false)
    private val restore = inputData.getString("restore")
    private val selected = inputData.getString("clip")
    private fun allowed() = app.backupWifi() && (manual || (inArchiveWindow(LocalTime.now().hour) &&
        app.getSystemService(BatteryManager::class.java).isCharging))
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        lock.withLock {
            val owner = store.get("cloud")
            if (owner.isBlank() || inputData.getString("owner") != owner || app.recovery.paused) return@withLock Result.success()
            if (!allowed()) {
                if(manual) store.set("backupState","等待已验证的非计费 Wi-Fi")
                return@withLock if(manual) Result.retry() else Result.success()
            }
            val begun = SystemClock.elapsedRealtime()
            try {
                val job = currentCoroutineContext().job
                val drive = app.cloud.recordingDrive(owner) {
                    job.ensureActive()
                    if (isStopped || !allowed()) throw DriveIssue("上传条件变化，已暂停",true)
                    store.get("cloud")==owner
                }
                val pins = store.get("pins.$owner").takeIf { it.isNotBlank() }?.let { wire.decodeFromString<DriveIndex>(it) } ?: DriveIndex()
                val folder = drive.directory(pins,"录音")
                store.set("pins.$owner",wire.encodeToString(pins))
                val remote = drive.recordingArchive(folder)
                val done = if (restore!=null) restoreDay(owner,remote,begun) else backup(owner,remote,begun)
                if (done) Result.success() else Result.retry()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (store.get("cloud")==owner) store.set("backupState",syncFailureHint(e,"录音"))
                if (e is java.io.IOException || e is DriveIssue && e.retryable) Result.retry() else Result.success()
            }
        }
    }
    private fun restoreDay(owner: String, remote: RecordingRemote, begun: Long): Boolean {
        val day = checkNotNull(restore)
        val items = remote.day(day)
        val file = File(store.root,"download.zip")
        val temp = File(store.root,"download.m4a")
        try {
            for (item in items) {
                val local = store.row(item.id)
                if (local!=null && store.audio(item.id).isFile && store.meta(item.id).isFile && local.remote==item.fileId) continue
                if (SystemClock.elapsedRealtime()-begun>360000) return false
                if (store.stats(owner).size + item.bytes > CACHE_LIMIT || store.root.usableSpace<RESERVE+2*item.bytes)
                    throw DriveIssue("空间不足，无法恢复更多录音")
                store.set("backupState","正在校验 $day 的云端录音")
                remote.download(item,file)
                val (entry,meta) = restoreArchive(file,item,temp)
                verify(entry.day==day && (local==null || local.owner==owner))
                val dest = store.audio(item.id)
                val target = store.meta(item.id)
                dest.parentFile!!.mkdirs()
                if (dest.exists()) verify(temp.recordingHash()==dest.recordingHash()) else check(temp.renameTo(dest))
                if (target.exists()) verify(wire.decodeFromString<SignedClip>(target.readText())==meta) else target.atomic(wire.encodeToString(meta))
                store.register(meta.checked(),protect=true)
                store.receipt(item.id,owner,item.fileId,item.sha,item.bytes)
                store.importEvents(entry)
            }
            store.set("backupState","$day · 已核对 ${items.size} 段，恢复的原件已保护")
            return true
        } finally { file.delete(); temp.delete() }
    }
    private fun backup(owner: String, remote: RecordingRemote, begun: Long): Boolean {
        val rows = selected?.let { id -> listOfNotNull(store.row(id)?.takeIf { it.owner.isEmpty() }) } ?: store.pending()
        val stats = store.stats(owner)
        if (!manual && rows.isEmpty() && stats.size<CACHE_LIMIT*95/100 && store.root.usableSpace>=RESERVE*2 &&
            store.get("clean")!=owner && stats.archived<ARCHIVE_LIMIT*95/100) return true
        var total = stats.archived
        if (remote.driveUsage() >= ARCHIVE_LIMIT*94/100) total = remote.usage()
        store.set("archiveUsage",total.toString())
        if (total >= ARCHIVE_LIMIT*95/100 && store.get("rotate")==owner) {
            for (n in 0 until 32) {
                if (SystemClock.elapsedRealtime()-begun>240000 || total < ARCHIVE_LIMIT*95/100) break
                val expired = store.expired(owner,System.currentTimeMillis()) ?: break
                if (store.get("rotate")!=owner || store.row(expired.id)!=expired) break
                val bytes = remote.confirm(expired).bytes
                remote.trash(expired); store.trashed(expired)
                total -= bytes
            }
        }
        val kbps = store.get("speed").toIntOrNull() ?: 256
        for (row in rows) {
            if (SystemClock.elapsedRealtime()-begun>360000) return false
            if (store.root.usableSpace < 50_000_000L) throw DriveIssue("空间不足，无法创建校验包")
            val file = File(store.root,"upload.zip")
            val entry = store.entry(row)
            // A resumed ZIP must be byte-for-byte identical even if annotations have changed.
            val cacheKey = "$owner/${row.id}"
            if (store.get("staged")!=cacheKey || !file.isFile || store.get("stagedHash")!=file.recordingHash()) {
                store.set("resume",""); store.set("staged","")
                file.outputStream().use { exportRecordings(it,listOf(entry), store::audio) }
                store.set("stagedHash",file.recordingHash()); store.set("staged",cacheKey)
            }
            if (total + file.length() > ARCHIVE_LIMIT) throw DriveIssue("录音归档达到 1 TB，已暂停上传；请核对回收策略")
            store.set("backupState","正在备份 ${row.day} 的录音")
            val item = remote.upload(entry,file,store.get("resume"),{ store.set("resume",it) },kbps)
            store.receipt(row.id,owner,item.fileId,item.sha,item.bytes)
            store.set("resume",""); store.set("staged",""); file.delete()
            total += item.bytes; store.set("archiveUsage",total.toString())
        }
        if (stats.size >= CACHE_LIMIT*95/100 || store.root.usableSpace < RESERVE*2 || store.get("clean")==owner) {
            store.set("clean",owner)
            for (old in store.evictable(owner)) {
                if (SystemClock.elapsedRealtime()-begun>360000) return false
                if (store.stats(owner).size <= CACHE_LIMIT*9/10 && store.root.usableSpace>=RESERVE*2) {
                    store.set("clean",""); break
                }
                remote.confirm(old)
                store.offload(old)
            }
        }
        val more = selected==null && store.pending().isNotEmpty()
        if (!more && total >= ARCHIVE_LIMIT*95/100 && store.get("alerted")!=owner) {
            app.recordWarning("云端录音接近 1 TB，请检查保留策略与保护状态")
            store.set("alerted",owner)
        }
        store.set("backupState",when {
            total>=ARCHIVE_LIMIT*95/100 -> "云端接近 1 TB，请检查保留策略"
            more -> "本批已核验，等待继续备份"
            else -> "已核验 · ${java.time.LocalDateTime.now().withNano(0)}"
        })
        return !more
    }
    companion object {
        private val lock = Mutex()
        private const val GROUP = "recordings.v1"
        private fun constraints(manual: Boolean) = Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED)
            .setRequiresCharging(!manual).build()
        internal fun disable(app: ToolboxApplication) {
            if (!recordingRoot(app).isDirectory) return
            app.recordings.set("cloud",""); app.recordings.cancelExpiry()
            WorkManager.getInstance(app).cancelAllWorkByTag(GROUP)
        }
        internal fun enable(app: ToolboxApplication, owner: String) {
            require(owner.matches(Regex("[a-f0-9]{64}")))
            app.recordings.set("cloud",owner)
            app.recordings.set("backupState","等待夜间充电并连接非计费 Wi-Fi")
            val task = PeriodicWorkRequestBuilder<RecordingBackup>(30,TimeUnit.MINUTES)
                .setInputData(workDataOf("owner" to owner)).setConstraints(constraints(false)).addTag(GROUP).build()
            WorkManager.getInstance(app).enqueueUniquePeriodicWork(GROUP,ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE,task)
        }
        internal fun now(app: ToolboxApplication, day: String? = null, clip: String? = null) {
            val owner = app.recordings.get("cloud")
            check(owner.isNotBlank())
            val task = OneTimeWorkRequestBuilder<RecordingBackup>().setConstraints(constraints(true))
                .setBackoffCriteria(BackoffPolicy.LINEAR,30,TimeUnit.SECONDS)
                .setInputData(workDataOf("owner" to owner,"now" to true,"restore" to day,"clip" to clip)).addTag(GROUP).build()
            app.recordings.set("backupState","任务已排队 · 仅在非计费 Wi-Fi 执行")
            WorkManager.getInstance(app).enqueueUniqueWork("$GROUP.now.$day.$clip",ExistingWorkPolicy.KEEP,task)
        }
    }
}
