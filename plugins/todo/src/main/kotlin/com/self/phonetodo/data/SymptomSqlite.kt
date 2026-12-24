package com.self.phonetodo.data

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.self.phonetodo.model.Symptom
import com.self.phonetodo.model.SymptomData
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// Compatibility probe only. No repository, database path or persistent connection.
internal fun checkSymptomSqlite(data: SymptomData): Int =
    SQLiteDatabase.create(null).use { checkSymptomSqlite(data, AndroidSymptomDb(it)) }

internal interface SymptomDb {
    fun begin()
    fun finish(success: Boolean)
    fun execute(sql: String, values: List<Any?> = emptyList())
    fun query(sql: String): List<List<Any?>>
}

private fun Symptom.columns(): List<Any?> = listOf(
    id, occurredAt, Json.encodeToString(labels), severity, Json.encodeToString(note), createdAt, updatedAt, deletedAt,
)

internal fun checkSymptomSqlite(data: SymptomData, db: SymptomDb): Int {
    // Revalidate even if a caller retained and mutated a backing list.
    val records = SymptomData(data.version, data.records).records
    // For this comparison only, skip labels considered whitespace on either platform.
    require(records.all { row -> row.labels.all { label -> label.any { !it.isWhitespace() && it != '\uFEFF' } } })
    db.execute("PRAGMA temp_store = MEMORY")
    db.begin()
    var success = false
    try {
        SymptomSql.create.forEach { db.execute(it) }
        records.forEach { db.execute(SymptomSql.insert, it.columns()) }
        verifySymptomSqlite(data, db)
        success = true
        return records.size
    } finally {
        db.finish(success)
    }
}

internal fun verifySymptomSqlite(source: SymptomData, db: SymptomDb): SymptomData {
    check(db.query(SymptomSql.version) == listOf(listOf(SymptomSql.schema.toLong())))
    check(db.query(SymptomSql.integrity) == listOf(listOf("ok")))
    val rows = db.query(SymptomSql.list)
    val restored = try {
        SymptomData(1, rows.map { row ->
            check(row.size == 8)
            fun text(index: Int) = checkNotNull(row[index] as? String)
            val deletedAt = row[7]
            check(deletedAt == null || deletedAt is Long)
            Symptom(
                id = text(0),
                occurredAt = text(1),
                labels = Json.decodeFromString<List<String>>(text(2)),
                severity = text(3),
                note = Json.decodeFromString<String>(text(4)),
                createdAt = checkNotNull(row[5] as? Long),
                updatedAt = checkNotNull(row[6] as? Long),
                deletedAt = deletedAt,
            ).also { check(it.columns() == row) } // Reject even equivalent but altered JSON.
        })
    } catch (invalid: IllegalArgumentException) {
        throw IllegalStateException("Invalid symptom read-back", invalid)
    }
    check(restored.version == source.version && restored.records == source.records.sortedBy { it.id })
    val visible = restored.records.filter { it.deletedAt == null }
        .sortedWith(compareBy({ it.occurredAt }, { it.createdAt }, { it.id }))
    check(db.query(SymptomSql.visible) == visible.map { listOf(it.id) })
    return restored
}

internal class AndroidSymptomDb(private val db: SQLiteDatabase) : SymptomDb {
    override fun begin() = db.beginTransaction()

    override fun finish(success: Boolean) {
        try {
            if (success) db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    override fun execute(sql: String, values: List<Any?>) {
        if (values.isEmpty()) db.execSQL(sql) else db.execSQL(sql, values.toTypedArray())
    }

    override fun query(sql: String): List<List<Any?>> = db.rawQuery(sql, null).use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                add(List(cursor.columnCount) { column ->
                    when (cursor.getType(column)) {
                        Cursor.FIELD_TYPE_NULL -> null
                        Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(column)
                        Cursor.FIELD_TYPE_STRING -> cursor.getString(column)
                        else -> error("Unexpected symptom column type")
                    }
                })
            }
        }
    }
}
