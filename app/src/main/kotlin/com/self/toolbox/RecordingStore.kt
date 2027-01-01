package com.self.toolbox

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.serialization.encodeToString
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

internal fun recordingRoot(ctx: Context) = File(ctx.noBackupFilesDir, "recordings")
internal fun recordingMarker(ctx: Context) = File(recordingRoot(ctx), "active")
internal data class RecordingRow(val id: String, val start: Long, val length: Long, val day: String,
    val bytes: Long, val locked: Boolean, val owner: String, val remote: String, val digest: String, val reason: String)
internal data class RecordingStats(val size: Long = 0, val pendingBytes: Long = 0, val pendingMs: Long = 0,
    val count: Int = 0, val archived: Long = 0)

/** Cross-process index. Only RecorderService writes journals and seals clips. Metadata mutations and
 * retention predicates share SQLite transactions, never a cross-process SharedPreferences cache. */
internal class RecordingStore(ctx: Context) : SQLiteOpenHelper(ctx, File(recordingRoot(ctx), "index.db").absolutePath, null, 1) {
    val root = recordingRoot(ctx)
    val spool = File(root, "open")
    init { root.mkdirs(); setWriteAheadLoggingEnabled(true) }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE kv(k TEXT PRIMARY KEY, v TEXT NOT NULL)")
        db.execSQL("CREATE TABLE events(at INTEGER, type TEXT, detail TEXT)")
        db.execSQL("CREATE INDEX events_time ON events(at)")
        db.execSQL("""CREATE TABLE clips(id TEXT PRIMARY KEY, start INTEGER, duration INTEGER, day TEXT, bytes INTEGER,
            locked INTEGER, owner TEXT DEFAULT '', remote TEXT DEFAULT '', digest TEXT DEFAULT '', reason TEXT,
            present INTEGER DEFAULT 1, archiveBytes INTEGER DEFAULT 0, expiry INTEGER DEFAULT 0)""")
        db.execSQL("CREATE INDEX by_day ON clips(day, start)")
        db.execSQL("CREATE INDEX backlog ON clips(present, owner, start)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) { error("Unknown recording library") }
    fun get(key: String): String = readableDatabase.rawQuery("SELECT v FROM kv WHERE k=?", arrayOf(key)).use {
        if (it.moveToFirst()) it.getString(0) else ""
    }
    fun set(key: String, value: String) = writableDatabase.execSQL("INSERT OR REPLACE INTO kv VALUES(?,?)", arrayOf(key,value))
    var plan: RecordingPlan
        get() = get("plan").takeIf { it.isNotEmpty() }?.let { wire.decodeFromString(it) } ?: RecordingPlan()
        set(value) = set("plan", wire.encodeToString(value))
    fun audio(id: String): File {
        require(clipName.matches(id))
        return File(root, "sessions/${id.take(8)}/$id.m4a")
    }
    fun meta(id: String) = File(audio(id).parentFile, "$id.meta.json")
    fun log(type: String, detail: String, at: Long = System.currentTimeMillis()) = writableDatabase.execSQL(
        "INSERT INTO events VALUES(?,?,?)", arrayOf<Any>(at,type,detail))
    fun events(from: Long, to: Long) = readableDatabase.rawQuery(
        "SELECT at,type,detail FROM events WHERE at>=? AND at<? ORDER BY at", arrayOf("$from","$to")).use { c ->
        buildList { while(c.moveToNext()) add(RecordingEvent(c.getLong(0), c.getString(1), c.getString(2))) }
    }
    fun importEvents(entry: ArchiveEntry) = transaction { db ->
        for (event in entry.events) {
            if (event.type !in setOf("bookmark","gap","resume","route","clock","start","stop","interrupted") ||
                event.atMs !in entry.startMs until entry.startMs+entry.durationMs || event.detail.length>200) continue
            db.execSQL("INSERT INTO events SELECT ?,?,? WHERE NOT EXISTS (SELECT 1 FROM events WHERE at=? AND type=? AND detail=?)",
                arrayOf<Any>(event.atMs,event.type,event.detail,event.atMs,event.type,event.detail))
        }
    }
    fun dayEvents(day: LocalDate): List<RecordingEvent> {
        fun epoch(d: LocalDate) = d.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        return events(epoch(day), epoch(day.plusDays(1)))
    }
    private fun <T> transaction(body: (SQLiteDatabase) -> T): T {
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try { return body(db).also { db.setTransactionSuccessful() } } finally { db.endTransaction() }
    }
    fun register(p: ClipPayload, protect: Boolean = false) = transaction { db ->
        val s = p.start
        val pin = protect || db.rawQuery("SELECT 1 FROM events WHERE type='protect' AND at BETWEEN ? AND ? LIMIT 1",
            arrayOf("${s.startMs - 900_000}", "${s.startMs + p.durationMs + 1_800_000}")).use { it.moveToFirst() }
        db.execSQL("INSERT OR IGNORE INTO clips(id,start,duration,day,bytes,locked,reason) VALUES(?,?,?,?,?,?,?)",
            arrayOf<Any>(s.id,s.startMs,p.durationMs,s.day,p.bytes,if(pin) 1 else 0,p.reason))
        db.execSQL("UPDATE clips SET present=1, expiry=0 WHERE id=?", arrayOf(s.id))
        if (protect) lock(s.id,true)
    }
    fun protectAround(time: Long) = transaction { db ->
        log("protect", "保护前 30 分钟和后 15 分钟", time)
        db.execSQL("UPDATE clips SET locked=1, expiry=0 WHERE start<=? AND start+duration>=?", arrayOf(time+900_000,time-1_800_000))
    }
    fun lock(id: String, pin: Boolean) = writableDatabase.execSQL(
        "UPDATE clips SET locked=?, expiry=0 WHERE id=? AND present=1", arrayOf<Any>(if(pin) 1 else 0,id))
    private fun rows(where: String, vararg args: String): List<RecordingRow> = readableDatabase.rawQuery(
        "SELECT id,start,duration,day,bytes,locked,owner,remote,digest,reason FROM clips WHERE $where", args).use { c ->
        buildList { while(c.moveToNext()) add(RecordingRow(c.getString(0), c.getLong(1), c.getLong(2), c.getString(3),
            c.getLong(4),c.getInt(5)!=0,c.getString(6),c.getString(7),c.getString(8),c.getString(9))) }
    }
    fun clips(day: String) = rows("present=1 AND day=? ORDER BY start DESC",day)
    fun pending() = rows("present=1 AND owner='' ORDER BY locked DESC, start LIMIT 32")
    fun row(id: String) = rows("id=?", id).singleOrNull()
    fun stats(owner: String) = readableDatabase.rawQuery("""SELECT SUM(bytes*present),
        SUM(CASE WHEN owner='' THEN bytes*present ELSE 0 END), SUM(CASE WHEN owner='' THEN duration*present ELSE 0 END),
        SUM(present), SUM(CASE WHEN owner=? THEN archiveBytes ELSE 0 END) FROM clips""", arrayOf(owner)).use {
        it.moveToFirst(); RecordingStats(it.getLong(0), it.getLong(1), it.getLong(2), it.getInt(3), it.getLong(4))
    }
    fun entry(row: RecordingRow) = ArchiveEntry(row.id,row.day,row.start,row.length,row.locked,events(row.start,row.start+row.length))
    fun receipt(id: String, owner: String, remote: String, digest: String, bytes: Long) = writableDatabase.execSQL(
        "UPDATE clips SET owner=?,remote=?,digest=?,archiveBytes=? WHERE id=? AND (owner='' OR owner=?)",
        arrayOf<Any>(owner,remote,digest,bytes,id,owner))
    fun evictable(owner: String) = rows("present=1 AND locked=0 AND owner=? AND remote<>'' AND digest<>'' ORDER BY start LIMIT 64", owner)
    // Caller must re-read remote identity + SHA before every removal, not just trust a cached receipt.
    fun offload(verified: RecordingRow) = transaction { db ->
        if (verified.locked || verified.owner.isBlank() || verified.remote.isBlank() || verified.digest.isBlank() ||
            rows("present=1 AND id=?", verified.id).singleOrNull() != verified || get("cloud") != verified.owner) return@transaction false
        db.execSQL("UPDATE clips SET present=0 WHERE id=?", arrayOf(verified.id))
        log("offload", verified.id)
        check(audio(verified.id).delete())
        meta(verified.id).delete()
        true
    }
    fun cancelExpiry() = transaction { db ->
        set("rotate","")
        db.execSQL("UPDATE clips SET expiry=0 WHERE expiry<>0")
    }
    fun expired(owner: String, now: Long): RecordingRow? = transaction { db ->
        if (owner.isBlank() || get("rotate")!=owner || get("cloud")!=owner) return@transaction null
        // Only this installation's own offloaded, unlocked archives, after a full week's notice.
        val next = rows("present=0 AND locked=0 AND owner=? AND remote<>'' ORDER BY start LIMIT 1", owner).firstOrNull()
            ?: return@transaction null
        val date = db.rawQuery("SELECT expiry FROM clips WHERE id=?", arrayOf(next.id)).use { it.moveToFirst(); it.getLong(0) }
        if (date == 0L) {
            // Trashed rows stay in the ledger with an empty remote. They must not
            // consume the notice batch or the next live archive may never get a date.
            db.execSQL("UPDATE clips SET expiry=? WHERE owner=? AND present=0 AND locked=0 AND expiry=0 AND id IN " +
                "(SELECT id FROM clips WHERE owner=? AND present=0 AND locked=0 AND remote<>'' AND expiry=0 ORDER BY start LIMIT 14000)",
                arrayOf<Any>(now+604800000L,owner,owner))
            log("expiry", "云端最早的未保护归档将在 7 天后进入回收站")
        }
        next.takeIf { date in 1..now }
    }
    fun trashed(row: RecordingRow) = transaction { db ->
        log("trash", row.id)
        db.execSQL("UPDATE clips SET remote='', archiveBytes=0 WHERE id=? AND remote=?", arrayOf(row.id,row.remote))
    }
}
