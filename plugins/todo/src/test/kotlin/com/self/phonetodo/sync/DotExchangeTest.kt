package com.self.phonetodo.sync

import com.self.phonetodo.data.MealRepository
import com.self.phonetodo.model.MealType
import com.self.toolbox.pluginapi.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import java.io.ByteArrayOutputStream

class DotExchangeTest {
    private class Tables(override val owner: String) : Handoff {
        val rows = mutableMapOf<String,MutableList<JsonArray>>()
        var denied = false
        override fun sheet(key: String, name: String): String { rows.getOrPut(name) { mutableListOf() }; return name }
        override fun readRows(id: String) = JsonArray(rows.getValue(id).toList())
        override fun append(id: String, row: JsonArray) { check(!denied); rows.getValue(id).add(row) }
        override fun photoLink(hash: String) = "https://drive.google.com/file/d/private/view"
    }
    @Test fun approvalRetryLateAnswerCancelAndCorrection() {
        val dir = Files.createTempDirectory("dot-meal").toFile()
        try {
            val tables = Tables("alice")
            val bytes = ByteArrayOutputStream().apply { ImageIO.write(BufferedImage(16,12,BufferedImage.TYPE_INT_RGB),"jpg",this) }.toByteArray()
            val files = object : CloudFiles {
                override fun checkActive() {}
                override fun names() = emptySet<String>()
                override fun read(name: String) = bytes
                override fun put(name: String, bytes: ByteArray) { assertEquals(name,"b-"+cloudHash(bytes)) }
            }
            var repo = MealRepository(dir).apply { activeOwner = { tables.owner } }
            repo.addCapturedMeal(MealType.DINNER,bytes,idOverride="old")
            repo.consent(tables.owner)
            DotExchange(repo,tables).run()
            val pending = tables.rows.getValue("待分析")
            assertTrue(pending.isEmpty())
            val id = repo.addCapturedMeal(MealType.DINNER,bytes,note="=只是文字",idOverride="new").id
            fun normalize() {
                val adapter = MealCloud { repo }
                val before = adapter.snapshot()
                adapter.apply(before,adapter.reconcile(before,emptyList(),false,files,null)) {}
            }
            normalize()
            tables.denied=true
            assertTrue(runCatching { DotExchange(repo,tables).run() }.exceptionOrNull() is CloudIssue)
            tables.denied=false
            repo = MealRepository(dir).apply { activeOwner = { tables.owner } }
            val exchange = DotExchange(repo,tables)
            exchange.run(); exchange.run()
            assertEquals(1,pending.size)
            assertTrue(pending.single()[6].jsonPrimitive.content.startsWith("备注"))
            fun answer(mark:String="已看图",food:String="豆腐") = JsonArray(pending.last().take(4) + listOf(mark,food,"100g","中","白色小块","油量","核实","X7",System.currentTimeMillis().toString()).map(::JsonPrimitive))
            val results = tables.rows.getValue("分析结果")
            val late=answer()
            results.add(answer("未取得图片")); results.add(answer(food="=公式")); results.add(answer(food="https://example.org"))
            exchange.run()
            fun job() = repo.data.value.jobs.getValue(id)
            assertTrue(job().candidates.isEmpty())
            repo.updateNote(id,"新备注")
            exchange.run()
            results.add(late); exchange.run()
            assertTrue(job().candidates.isEmpty())
            val other=Tables("bob")
            DotExchange(repo,other).run(); assertTrue(other.rows.isEmpty())
            repo.decide(id,"cancel"); exchange.run()
            assertEquals("撤回",pending.last()[4].jsonPrimitive.content)
            repo.decide(id,"retry"); exchange.run()
            results.add(answer()); results.add(answer()); exchange.run()
            val original = repo.data.value.records.single { it.id == id }
            assertNull(DotProtocol.result(answer(),job(),original.copy(note="远端更改"),System.currentTimeMillis()))
            repo.decide(id,"confirm",job().candidates.single(),"豆干")
            exchange.run(); exchange.run()
            assertEquals("已完成",pending.last()[4].jsonPrimitive.content)
            assertEquals("豆干",repo.data.value.records.single { it.id==id }.analysis?.summary)
            assertEquals(listOf("豆干"),repo.data.value.records.single { it.id==id }.analysis?.foods)
            assertFalse(repo.data.value.jobs.containsKey("old"))
        } finally { dir.deleteRecursively() }
    }
}
