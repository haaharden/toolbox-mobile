package com.self.phonetodo

import com.self.phonetodo.sync.SymptomCloud
import com.self.toolbox.pluginapi.CloudFiles
import java.io.File
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Test

class SymptomConflictTest {
    private val files = object : CloudFiles {
        override fun names(): Set<String> = error("No attachments")
        override fun read(name: String): ByteArray = error("No attachments")
        override fun put(name: String, bytes: ByteArray): Unit = error("No attachments")
        override fun checkActive() = Unit
    }

    @Test
    fun bothHeadOrdersMatchWindows() {
        val cloud = SymptomCloud { error("Reconcile should not open the repository") }
        val fixture = Json.parseToJsonElement(File("contract/golden/cases/symptom-conflicts.json").readText()).jsonObject
        val base = fixture.getValue("base").jsonObject
        val cases = fixture.getValue("cases").jsonArray
        assertEquals(7, cases.size)
        for (entry in cases) {
            val case = entry.jsonObject
            val docs = listOf("a", "b").associateWith { key ->
                val row = JsonObject(base + case.getValue(key).jsonObject)
                buildJsonObject {
                    put("version", 1)
                    put("records", JsonArray(listOf(row)))
                }
            }
            val expected = docs.getValue(case.getValue("winner").jsonPrimitive.content)
            val label = case.getValue("name").jsonPrimitive.content
            for ((local, head) in listOf("a" to "b", "b" to "a")) {
                val actual = cloud.reconcile(docs.getValue(local), listOf(docs.getValue(head)), false, files, null)
                assertEquals(label, expected, actual)
            }
        }
    }
}
