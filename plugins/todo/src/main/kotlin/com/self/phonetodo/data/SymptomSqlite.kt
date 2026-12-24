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
    db.execute("PRAGMA temp_store = MEMORY")
    db.begin()
    var success = false
    try {
        SymptomSql.create.forEach { db.execute(it) }
        records.forEach { db.execute(SymptomSql.insert, it.columns()) }
        check(db.query(SymptomSql.version) == listOf(listOf(SymptomSql.schema.toLong())))
        check(db.query(SymptomSql.integrity) == listOf(listOf("ok")))
        check(db.query(SymptomSql.list) == records.sortedBy { it.id }.map { it.columns() })
        val visible = records.filter { it.deletedAt == null }
            .sortedWith(compareBy({ it.occurredAt }, { it.createdAt }, { it.id }))
        check(db.query(SymptomSql.visible) == visible.map { listOf(it.id) })
        success = true
        return records.size
    } finally {
        db.finish(success)
    }
}

private class AndroidSymptomDb(private val db: SQLiteDatabase) : SymptomDb {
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
