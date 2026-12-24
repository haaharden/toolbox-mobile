package com.self.phonetodo.data

import com.self.phonetodo.model.SymptomData
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import java.sql.Types
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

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

    private fun assertEmpty(db: SymptomDb) {
        assertEquals(listOf(listOf(0L)), db.query(SymptomSql.version))
        assertEquals(emptyList<Any>(), db.query("SELECT name FROM sqlite_master"))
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
