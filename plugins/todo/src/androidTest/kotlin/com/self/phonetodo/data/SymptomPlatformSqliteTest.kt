package com.self.phonetodo.data

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.self.phonetodo.model.SymptomData
import java.io.File
import java.nio.file.Files
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Library test APK only. Never open the host application's files or databases. */
@RunWith(AndroidJUnit4::class)
class SymptomPlatformSqliteTest {
    @Test
    fun nativeRollbackRetryAndReadOnlyReopen() {
        val context = InstrumentationRegistry.getInstrumentation().context
        check(context.packageName == "com.self.phonetodo.test")
        val source = context.assets.open("symptoms-sqlite.json").bufferedReader().use {
            Json.decodeFromString<SymptomData>(it.readText())
        }
        val expected = source.copy(records = source.records.sortedBy { it.id })
        assertEquals(5, checkSymptomSqlite(source))
        val dir = Files.createTempDirectory(context.cacheDir.toPath(), "symptom-").toFile()
        try {
            val path = File(dir, "candidate.sqlite")
            SQLiteDatabase.openOrCreateDatabase(path, null).use { database ->
                val db = AndroidSymptomDb(database)
                val interrupted = object : SymptomDb by db {
                    override fun execute(sql: String, values: List<Any?>) {
                        db.execute(sql, values)
                        if (sql == SymptomSql.insert) throw InterruptedException()
                    }
                }
                val failure = runCatching { checkSymptomSqlite(source, interrupted) }.exceptionOrNull()
                assertTrue(failure is InterruptedException)
                assertEquals(0, database.version)
                assertEquals(5, checkSymptomSqlite(source, db))
            }
            val rows = SQLiteDatabase.openDatabase(path.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use {
                assertTrue(it.isReadOnly)
                verifySymptomSqlite(source, AndroidSymptomDb(it))
            }
            assertEquals(expected, rows)
            val export = File(dir, "export").apply { check(mkdir()) }
            File(export, "symptoms.json").writeText(Json.encodeToString(rows))
            assertEquals(expected, SymptomRepository(export).data.value)
        } finally {
            check(dir.deleteRecursively())
        }
    }
}
