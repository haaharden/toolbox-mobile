package com.self.phonetodo.sync

import com.self.phonetodo.core.computeMealInputDigest
import com.self.phonetodo.model.MealAnalysis
import com.self.toolbox.pluginapi.DotCloudReceipt
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class DotMealInboxTest {
    private val hash = "a".repeat(64)
    private val now = 120L
    private val dinner = Photo("d1", "2026-12-27", "dinner", 10, "dinner-1830-d1", hash, "  少  油  ", null, 11, null)
    private val payload = buildJsonObject {
        put("action", "meal_analysis")
        put("requestId", "meal-001")
        put("id", dinner.id)
        put("expected", dinner.updatedAt)
        put("hash", hash)
        put("summary", "  饭\r\n菜  ")
        putJsonArray("foods") { add("  米饭 "); add("蔬菜") }
        put("riskLevel", "unknown")
    }
    private fun projection(vararg photos: Photo) = buildJsonObject {
        put("version", 1)
        put("records", todoCodec.encodeToJsonElement(photos.toList()))
    }
    private fun command(vararg fields: Pair<String, JsonElement>) = JsonObject(payload + fields).toString()

    @Test fun disabledByDefaultAndRechecksPermissionForEveryRead() {
        val data = projection(dinner)
        var enabled = true
        val scope = MealCloud(acceptsDot = { enabled }) { error("unused") }
        assertTrue(scope.dotEnabled())
        assertEquals("applied", scope.receiveDot(data, command(), emptySet()).receipts.single().status)
        enabled = false
        for (cloud in listOf(scope, MealCloud { error("unused") })) {
            assertFalse(cloud.dotEnabled())
            val result = cloud.receiveDot(data, command(), emptySet())
            assertTrue(result.receipts.isEmpty())
            assertSame(data, result.data)
        }
    }

    @Test fun onlyAddsAnalysisAndDeduplicatesAcrossScopesBatchesAndConflicts() {
        val other = dinner.copy(id = "d2")
        val data = projection(other, dinner)
        val input = listOf(
            "not-json", command("requestId" to JsonPrimitive("short")), command("action" to JsonPrimitive("todo_add")),
            command("siboNotes" to JsonPrimitive(" \r "), "detailMarkdown" to JsonPrimitive(" 一\r二 ")),
            command(), command("requestId" to JsonPrimitive("meal-002")),
        ).joinToString("\n")
        val batch = applyMealDotInbox(data, input, emptySet(), now)
        val analysis = MealAnalysis(
            mealId = dinner.id, dateKey = dinner.dateKey, mealType = dinner.mealType, analyzedAt = now,
            summary = "饭\n菜", foods = listOf("米饭", "蔬菜"), riskLevel = "unknown", detailMarkdown = "一\n二",
            confirmed = false, inputVersion = computeMealInputDigest(hash, dinner.note),
        )
        assertEquals(projection(other, dinner.copy(analysis = analysis)), batch.data)
        assertEquals(listOf(
            DotCloudReceipt("meal-001", "meal_analysis", "applied", dinner.id),
            DotCloudReceipt("meal-002", "meal_analysis", "rejected", code = "conflict"),
        ), batch.receipts)
        val replay = applyMealDotInbox(batch.data, input, batch.receipts.map { it.requestId }.toSet(), now + 1)
        assertSame(batch.data, replay.data)
        assertTrue(replay.receipts.isEmpty())
        for (habits in listOf(true, false)) {
            assertTrue(applyDotInbox(data, habits, command(), emptySet(), now).receipts.isEmpty())
        }
    }

    @Test fun staleMissingDeletedCardNonDinnerAndExistingAnalysesAreConflicts() {
        for (target in listOf(
            dinner.copy(updatedAt = 12, note = "备注改过"), dinner.copy(hash = "b".repeat(64)),
            dinner.copy(hash = null), dinner.copy(id = "other"), dinner.copy(deletedAt = 12),
            dinner.copy(fileStem = "card-d1"), dinner.copy(mealType = "lunch"),
            dinner.copy(analysis = MealAnalysis()), dinner.copy(analysis = MealAnalysis(confirmed = true)),
        )) {
            val data = projection(target)
            val result = applyMealDotInbox(data, command(), emptySet(), now)
            assertSame(data, result.data)
            assertEquals(DotCloudReceipt("meal-001", "meal_analysis", "rejected", code = "conflict"), result.receipts.single())
        }
    }

    @Test fun invalidInputIsRejectedBeforeLookupAndConsumesTheRequestId() {
        val missing = projection()
        val invalid = listOf(
            "id" to JsonPrimitive(" d1"), "id" to JsonPrimitive("a".repeat(33)),
            "expected" to JsonPrimitive(-1), "expected" to JsonPrimitive(1.5), "expected" to JsonPrimitive("11"),
            "expected" to JsonPrimitive(9_007_199_254_740_992L),
            "hash" to JsonPrimitive(hash.uppercase()), "hash" to JsonPrimitive(hash.dropLast(1)),
            "summary" to JsonPrimitive(" \r "), "summary" to JsonPrimitive("🍚".repeat(250) + " "),
            "foods" to JsonPrimitive("米饭"), "foods" to JsonArray(emptyList()),
            "foods" to JsonArray(listOf(JsonPrimitive(1))), "foods" to JsonArray(listOf(JsonPrimitive(" "))),
            "foods" to JsonArray(listOf(JsonPrimitive("a".repeat(101)))), "foods" to JsonArray(List(31) { JsonPrimitive("a") }),
            "riskLevel" to JsonPrimitive(" low"), "riskLevel" to JsonPrimitive("other"),
            "siboNotes" to JsonNull, "siboNotes" to JsonPrimitive("a".repeat(1001)),
            "detailMarkdown" to JsonPrimitive("a\u0000b"), "detailMarkdown" to JsonPrimitive("a".repeat(4001)),
            "confirmed" to JsonPrimitive(true),
        )
        for (field in invalid) {
            val result = applyMealDotInbox(missing, command(field) + "\n" + command(), emptySet(), now)
            assertSame(missing, result.data)
            assertEquals(field.first, DotCloudReceipt("meal-001", "meal_analysis", "rejected", code = "invalid"), result.receipts.single())
        }
    }

    @Test fun acceptsSafeIntegerAndTextBoundariesWithoutIncrementingTheRecordClock() {
        val max = 9_007_199_254_740_991L
        val data = projection(dinner.copy(updatedAt = max))
        val input = command(
            "expected" to JsonPrimitive(max), "summary" to JsonPrimitive("🍚".repeat(250)),
            "foods" to JsonArray(List(30) { JsonPrimitive("a".repeat(100)) }),
            "siboNotes" to JsonPrimitive("s".repeat(1000)), "detailMarkdown" to JsonPrimitive("d".repeat(4000)),
        )
        val result = applyMealDotInbox(data, input, emptySet(), now)
        assertEquals("applied", result.receipts.single().status)
        assertEquals(JsonPrimitive(max), result.data.getValue("records").jsonArray.single().jsonObject["updatedAt"])
    }
}
