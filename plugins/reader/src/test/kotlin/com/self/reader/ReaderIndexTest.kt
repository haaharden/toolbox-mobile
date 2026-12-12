package com.self.reader

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderIndexTest {
    @Test fun firstPaintUsesTheSelectedThemeBeforeStylesAndScriptsLoad() {
        val index = File("src/main/assets/reader/index.html")
        for (theme in listOf("dark", "light")) {
            val html = readerIndex(index.inputStream(), dark = theme == "dark").bufferedReader().use { it.readText() }
            val root = html.substringAfter("<html ").substringBefore(">")
            assertTrue(root.contains("class=\"$theme\""))
            assertFalse(html.contains("{{theme}}"))
            assertTrue(html.contains("阅读"))
        }
    }
}
