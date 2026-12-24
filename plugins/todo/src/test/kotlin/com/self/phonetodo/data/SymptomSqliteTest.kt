package com.self.phonetodo.data

import com.self.phonetodo.model.SymptomData
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import java.sql.Types
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.sqlite.SQLiteConfig

class SymptomSqliteTest {
    private val fixture = Json.decodeFromString<SymptomData>(File("contract/golden/cases/symptoms-sqlite.json").readText())

    private fun inMemory(test: (SymptomDb) -> Unit) {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { test(JdbcSymptomDb(it)) }
    }

    @Test
    fun goldenRoundTrip() = inMemory { db ->
        assertEquals(5, checkSymptomSqlite(fixture, db))
        assertEquals("5314", db.query(SymptomSql.visible).joinToString("") { (it.single() as String).takeLast(1) })
        val rows = db.query(SymptomSql.list)
        assertEquals(5, rows.size)
        fixture.records.sortedBy { it.id }.zip(rows).forEach { (expected, row) ->
            assertEquals(expected.id, row[0])
            assertEquals(expected.occurredAt, row[1])
            assertEquals(expected.labels, Json.decodeFromString<List<String>>(row[2] as String))
            assertEquals(expected.severity, row[3])
            assertEquals(expected.note, Json.decodeFromString<String>(row[4] as String))
            assertEquals(expected.createdAt, row[5])
            assertEquals(expected.updatedAt, row[6])
            assertEquals(expected.deletedAt, row[7])
        }
    }

    @Test
    fun emptyAndAllDeletedUseFreshDatabases() {
        inMemory { assertEquals(0, checkSymptomSqlite(SymptomData(1, emptyList()), it)) }
        val max = 9007199254740991L
        val deleted = fixture.records.first().copy(labels = listOf("a\u0000b", "🥣"), createdAt = max, updatedAt = max, deletedAt = max)
        inMemory { db ->
            assertEquals(1, checkSymptomSqlite(SymptomData(1, listOf(deleted)), db))
            assertEquals(emptyList<Any>(), db.query(SymptomSql.visible))
        }
    }

    @Test
    fun invalidBackingListIsRejectedBeforeImport() = inMemory { db ->
        val records = fixture.records.toMutableList()
        val data = SymptomData(1, records)
        records[0] = records.first().copy(occurredAt = "2023-02-29T02:34")
        assertThrows(IllegalArgumentException::class.java) { checkSymptomSqlite(data, db) }
        assertEmpty(db)
    }

    @Test
    fun failedBoundInsertRollsBackSchemaAndEarlierRows() = inMemory { db ->
        val duplicate = object : SymptomDb by db {
            override fun execute(sql: String, values: List<Any?>) {
                db.execute(sql, values)
                if (sql == SymptomSql.insert) db.execute(sql, values)
            }
        }
        assertThrows(SQLException::class.java) { checkSymptomSqlite(fixture, duplicate) }
        assertEmpty(db)
    }

    @Test
    fun failedReadBackRollsBackBeforeCommit() {
        for (target in listOf(SymptomSql.version, SymptomSql.integrity, SymptomSql.list, SymptomSql.visible)) {
            inMemory { db ->
                val faulty = object : SymptomDb by db {
                    override fun query(sql: String): List<List<Any?>> {
                        if (sql != target) return db.query(sql)
                        return when (sql) {
                            SymptomSql.version -> db.query("SELECT 0")
                            SymptomSql.integrity -> db.query("SELECT 'failed'")
                            SymptomSql.visible -> db.query(sql).reversed()
                            else -> {
                                db.execute("UPDATE symptoms SET note_json = 'null' WHERE deleted_at IS NOT NULL")
                                db.query(sql)
                            }
                        }
                    }
                }
                assertThrows(IllegalStateException::class.java) { checkSymptomSqlite(fixture, faulty) }
                assertEmpty(db)
            }
        }
    }

    @Test
    fun rejectsWrongStorageTypesAndEquivalentJson() = inMemory { db ->
        checkSymptomSqlite(fixture, db)
        for (change in listOf("created_at = 1.5", "note_json = ' ' || note_json")) {
            db.execute("SAVEPOINT altered")
            db.execute("UPDATE symptoms SET $change WHERE deleted_at IS NOT NULL")
            assertThrows(IllegalStateException::class.java) { verifySymptomSqlite(fixture, db) }
            db.execute("ROLLBACK TO altered")
            db.execute("RELEASE altered")
        }
    }

    @Test
    fun skipsLabelsConsideredBlankByEitherClient() = inMemory { db ->
        val unsupported = fixture.records.first().copy(labels = listOf(" \uFEFF "))
        assertThrows(IllegalArgumentException::class.java) {
            checkSymptomSqlite(SymptomData(1, listOf(unsupported)), db)
        }
        assertEmpty(db)
    }

    private fun assertEmpty(db: SymptomDb) {
        assertEquals(listOf(listOf(0L)), db.query(SymptomSql.version))
        assertEquals(emptyList<Any>(), db.query("SELECT name FROM sqlite_master"))
    }
}

class SymptomSqliteDiskTest {
    @get:Rule val temp = TemporaryFolder()
    private val primary = File("contract/golden/cases/symptoms-sqlite.json").readBytes()
    private val source = Json.decodeFromString<SymptomData>(primary.decodeToString())
    private val older = source.copy(records = source.records.dropLast(1))
    private val backup = Json.encodeToString(older).encodeToByteArray()
    private val file get() = File(temp.root, "symptoms.sqlite")

    @Before
    fun prepare() {
        temp.newFile("symptoms.json").writeBytes(primary)
        temp.newFile("symptoms.json.bak").writeBytes(backup)
    }

    @After
    fun unchanged() {
        assertArrayEquals(primary, File(temp.root, "symptoms.json").readBytes())
        assertArrayEquals(backup, File(temp.root, "symptoms.json.bak").readBytes())
    }

    private enum class Fault { MID_INSERT, BEFORE_COMMIT, AFTER_COMMIT }
    private class Injected : RuntimeException()

    private fun importFresh(fault: Fault? = null) {
        val data = Json.decodeFromString<SymptomData>(File(temp.root, "symptoms.json").readText())
        check(!file.exists())
        DriverManager.getConnection("jdbc:sqlite:$file").use { connection ->
            val db = JdbcSymptomDb(connection)
            assertEquals(listOf(listOf("delete")), db.query("PRAGMA journal_mode = DELETE"))
            db.execute("PRAGMA synchronous = FULL")
            assertEquals(listOf(listOf(2L)), db.query("PRAGMA synchronous"))
            val probe = object : SymptomDb by db {
                var inserted = 0
                override fun execute(sql: String, values: List<Any?>) {
                    db.execute(sql, values)
                    if (sql == SymptomSql.insert && ++inserted == 2) {
                        assertTrue(File("$file-journal").length() > 0)
                        if (fault == Fault.MID_INSERT) throw Injected()
                    }
                }

                override fun finish(success: Boolean) {
                    if (success && fault == Fault.BEFORE_COMMIT) {
                        db.finish(false)
                        throw Injected()
                    }
                    db.finish(success)
                    if (success && fault == Fault.AFTER_COMMIT) throw Injected()
                }
            }
            assertEquals(data.records.size, checkSymptomSqlite(data, probe))
        }
    }

    private fun <T> reopen(read: (SymptomDb) -> T): T {
        val config = SQLiteConfig().apply { setReadOnly(true) }
        return DriverManager.getConnection("jdbc:sqlite:$file", config.toProperties()).use {
            assertTrue(it.isReadOnly)
            read(JdbcSymptomDb(it))
        }
    }

    private fun readBack(expected: SymptomData = source) = reopen { verifySymptomSqlite(expected, it) }

    @Test
    fun reopenedRowsRoundTripThroughV1Repository() {
        importFresh()
        val restored = readBack()
        assertEquals(source, SymptomRepository(temp.root).data.value)
        assertEquals(source.copy(records = source.records.sortedBy { it.id }), restored)
        val export = temp.newFolder("export")
        File(export, "symptoms.json").writeText(Json.encodeToString(restored))
        assertEquals(restored, SymptomRepository(export).data.value)
        assertThrows(IllegalStateException::class.java) { readBack(older) }
        val changed = source.records.map { if (it.deletedAt == null) it else it.copy(note = "changed") }
        assertThrows(IllegalStateException::class.java) { readBack(source.copy(records = changed)) }
    }

    @Test
    fun interruptedImportLeavesNoSchemaAndCanRetry() {
        for (fault in listOf(Fault.MID_INSERT, Fault.BEFORE_COMMIT)) {
            assertThrows(Injected::class.java) { importFresh(fault) }
            reopen { db ->
                assertEquals(listOf(listOf(0L)), db.query(SymptomSql.version))
                assertEquals(emptyList<Any>(), db.query("SELECT name FROM sqlite_master"))
            }
            unchanged()
            check(file.delete())
        }
        importFresh()
        readBack()
    }

    @Test
    fun lostCommitAcknowledgementLeavesCompleteDatabase() {
        assertThrows(Injected::class.java) { importFresh(Fault.AFTER_COMMIT) }
        readBack()
    }

    @Test
    fun invalidAndTruncatedFilesAreRejected() {
        importFresh()
        val header = file.readBytes().copyOf(32)
        for (bytes in listOf("not a database".encodeToByteArray(), header)) {
            file.writeBytes(bytes)
            // Depending on SQLite's pager a short file can look empty (user_version 0).
            val rejection = runCatching { readBack() }.exceptionOrNull()
            assertTrue(rejection is SQLException || rejection is IllegalStateException)
            assertArrayEquals(bytes, file.readBytes())
        }
    }
}

private class JdbcSymptomDb(private val db: Connection) : SymptomDb {
    override fun begin() { db.autoCommit = false }

    override fun finish(success: Boolean) {
        if (success) db.commit() else db.rollback()
    }

    override fun execute(sql: String, values: List<Any?>) {
        db.prepareStatement(sql).use { statement ->
            values.forEachIndexed { index, value ->
                when (value) {
                    null -> statement.setNull(index + 1, Types.INTEGER)
                    is Long -> statement.setLong(index + 1, value)
                    is String -> statement.setString(index + 1, value)
                    else -> error("Unexpected bind type")
                }
            }
            statement.execute()
        }
    }

    override fun query(sql: String): List<List<Any?>> = db.createStatement().use { statement ->
        statement.executeQuery(sql).use { rows ->
            val width = rows.metaData.columnCount
            buildList {
                while (rows.next()) {
                    add(List(width) { column ->
                        when (val value = rows.getObject(column + 1)) {
                            is Int -> value.toLong()
                            else -> value
                        }
                    })
                }
            }
        }
    }
}
