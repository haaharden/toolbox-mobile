package com.self.phonetodo.core

import com.self.phonetodo.data.ArticleRepository
import com.self.phonetodo.sync.ArticleCloud
import com.self.toolbox.pluginapi.CloudFiles
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class GoldenContractTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val emptyFiles = object : CloudFiles {
        override fun checkActive() {}
        override fun names(): Set<String> = emptySet()
        override fun read(name: String): ByteArray = error("unexpected read: $name")
        override fun put(name: String, bytes: ByteArray) = error("unexpected put: $name")
        override fun recover(name: String): ByteArray? = null
        override fun protect(name: String, bytes: ByteArray) {}
    }

    private fun loadGolden(): JsonObject {
        val raw = File("contract/golden/cases/golden-vectors.json").readText(Charsets.UTF_8)
        // Verify parity with workspace shared-schema/golden-vectors.json when present
        val shared = listOf(
            File("../../shared-schema/golden-vectors.json"),
            File("../../../shared-schema/golden-vectors.json"),
        ).firstOrNull { it.isFile }
        if (shared != null) {
            assertEquals(
                shared.readText(Charsets.UTF_8).replace("\r\n", "\n"),
                raw.replace("\r\n", "\n"),
            )
        }
        return json.parseToJsonElement(raw).jsonObject
    }

    private data class SimpleRecord(val id: String, val updatedAt: Long, val deletedAt: Long?)

    @Test
    fun tombstoneMergeOrder_neverResurrectsExpiredDeletion() {
        val golden = loadGolden()
        val nowMs = golden.getValue("nowMs").jsonPrimitive.long
        val retentionMs = golden.getValue("tombstoneRetentionMs").jsonPrimitive.long
        val tc = golden.getValue("tombstoneMergeOrderCase").jsonObject

        fun parse(obj: JsonObject) = SimpleRecord(
            id = obj.getValue("id").jsonPrimitive.content,
            updatedAt = obj.getValue("updatedAt").jsonPrimitive.long,
            deletedAt = obj["deletedAt"]?.let { if (it.toString() == "null") null else it.jsonPrimitive.long },
        )

        val live = parse(tc.getValue("liveRecord").jsonObject)
        val tomb = parse(tc.getValue("tombstoneRecord").jsonObject)
        val cmp = compareBy<SimpleRecord>({ it.updatedAt }, { it.deletedAt != null })

        val ab = mergeAllHeads(listOf(listOf(live), listOf(tomb)), { it.id }, cmp, { it.deletedAt }, retentionMs, nowMs)
        val ba = mergeAllHeads(listOf(listOf(tomb), listOf(live)), { it.id }, cmp, { it.deletedAt }, retentionMs, nowMs)
        assertTrue(ab.isEmpty())
        assertTrue(ba.isEmpty())
    }

    @Test
    fun concurrentArticleEditAndProgress_mergeDeterministicallyAndPreserveExtAndLinks() {
        val golden = loadGolden()
        val tc = golden.getValue("articleConcurrentProgressCase").jsonObject
        val docA = tc.getValue("docA").jsonObject
        val docB = tc.getValue("docB").jsonObject
        val expected = tc.getValue("expected").jsonObject

        val dir = Files.createTempDirectory("golden-article-test").toFile()
        try {
            val cloud = ArticleCloud { ArticleRepository(dir) }
            val mergedAB = cloud.reconcile(docA, listOf(docB), first = false, files = emptyFiles, restore = null)
            val mergedBA = cloud.reconcile(docB, listOf(docA), first = false, files = emptyFiles, restore = null)
            assertEquals(mergedAB, mergedBA)

            val art = mergedAB.getValue("articles").jsonArray.single().jsonObject
            assertEquals(expected.getValue("articleTitleZh").jsonPrimitive.content, art.getValue("titleZh").jsonPrimitive.content)
            val tags = art.getValue("ext").jsonObject.getValue("ai").jsonObject.getValue("tags").jsonArray.map { it.jsonPrimitive.content }
            val expectedTags = expected.getValue("articleExtAiTags").jsonArray.map { it.jsonPrimitive.content }
            assertEquals(expectedTags, tags)

            val prog = mergedAB.getValue("progresses").jsonArray.single().jsonObject
            assertEquals(expected.getValue("progressValue").jsonPrimitive.double, prog.getValue("progress").jsonPrimitive.double, 0.0001)
            assertEquals(expected.getValue("progressAnchor").jsonPrimitive.content, prog.getValue("anchor").jsonPrimitive.content)
            assertEquals(expected.getValue("commandCount").jsonPrimitive.content.toInt(), mergedAB.getValue("commands").jsonArray.size)
            assertEquals(expected.getValue("linkCount").jsonPrimitive.content.toInt(), mergedAB.getValue("links").jsonArray.size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun mealInputDigest_matchesCanonicalGoldenHash() {
        val golden = loadGolden()
        val tc = golden.getValue("mealInputDigestCase").jsonObject
        val digest = computeMealInputDigest(
            tc.getValue("photoHash").jsonPrimitive.content,
            tc.getValue("note").jsonPrimitive.content,
        )
        assertEquals(tc.getValue("expectedDigest").jsonPrimitive.content, digest)
    }
}
