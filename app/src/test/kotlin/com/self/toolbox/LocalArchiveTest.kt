package com.self.toolbox

import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalArchiveTest {
    @get:Rule val folder = TemporaryFolder()

    private fun File.put(name: String, text: String) = resolve(name).apply {
        parentFile!!.mkdirs()
        writeText(text)
    }

    private fun archive(vararg entries: Pair<String, String>): ByteArray {
        val buffer = ByteArrayOutputStream()
        ZipOutputStream(buffer).use { zip ->
            entries.forEach { (path, data) ->
                zip.putNextEntry(ZipEntry(path))
                zip.write(data.toByteArray())
                zip.closeEntry()
            }
        }
        return buffer.toByteArray()
    }

    @Test fun exportsOnlyBusinessFilesAndRestoresWithoutOverwriting() {
        val old = folder.newFolder()
        val stage = folder.newFolder()
        val root = folder.newFolder()
        old.put("phone-todo-data/settings.json", "excluded")
        old.put("phone-todo-data/data.json", """{"version":6,"todos":[],"plans":[],"completions":[]}""")
        old.put("phone-todo-data/meals/meals.json", """{"version":1,"records":[{"localImageName":"meal-1.jpg"}],"jobs":{},"dotOwner":"excluded"}""")
        val jpeg = byteArrayOf(-1, -40, 11, 12, -1, -39)
        old.put("phone-todo-data/meals/images/meal-1.jpg", "").writeBytes(jpeg)
        old.put("phone-todo-data/meals/images/unrelated.jpg", "excluded")
        val id = MessageDigest.getInstance("SHA-256").digest("book".toByteArray()).toHexString()
        old.put("plugins/reader/b-$id", "book")
        old.put("plugins/reader/shelf", """{"v":1,"device":"device-A","books":{"$id":{"id":"$id"}},"revisions":{"$id":"abc"},"cached":[],"seen":["old"]}""")
        val bytes = ByteArrayOutputStream()
        val manifest = LocalArchive.export(old, bytes)
        assertEquals(manifest, LocalArchive.read(bytes.toByteArray().inputStream()))
        assertEquals(manifest, LocalArchive.read(bytes.toByteArray().inputStream(), stage))
        assertFalse(stage.resolve("phone-todo-data/settings.json").exists())
        assertFalse(stage.resolve("phone-todo-data/meals/images/unrelated.jpg").exists())
        assertFalse(stage.resolve("phone-todo-data/meals/meals.json").readText().contains("excluded"))
        assertFalse(stage.resolve("plugins/reader/shelf").readText().contains("device-A"))
        root.resolve("plugins/reader").mkdirs()
        LocalArchive.install(root, stage)
        LocalArchive.recover(root)
        assertEquals("book", root.resolve("plugins/reader/b-$id").readText())
        assertArrayEquals(jpeg, root.resolve("phone-todo-data/meals/images/meal-1.jpg").readBytes())
        assertThrows(IllegalStateException::class.java) { LocalArchive.install(root, folder.newFolder()) }
        assertTrue(old.resolve("phone-todo-data/settings.json").isFile)
    }

    @Test fun rejectsNonBusinessPathsBadDigestAndMissingAttachments() {
        val old = folder.newFolder()
        val stage = folder.newFolder()
        for (name in listOf("../unsafe.json", "phone-todo-data/settings.json", "drive/settings.json",
            "phone-todo-data/meals/images/../../../unsafe.jpg", "plugins/reader/b-" + "a".repeat(64))) {
            val forged = archive(name to "abc")
            assertThrows(IllegalStateException::class.java) { LocalArchive.read(forged.inputStream(), stage) }
        }
        assertFalse(File(stage.parentFile, "unsafe.json").exists())
        val wrong = archive("phone-todo-data/data.json" to "{}", "toolbox-backup-v1.sha256" to "bad")
        assertThrows(IllegalStateException::class.java) { LocalArchive.read(wrong.inputStream()) }
        old.put("phone-todo-data/meals/meals.json", """{"version":1,"records":[{"localImageName":"missing.jpg"}]}""")
        assertThrows(IllegalStateException::class.java) { LocalArchive.export(old, ByteArrayOutputStream()) }
        old.put("phone-todo-data/meals/images/missing.jpg", "malformed")
        assertThrows(IllegalStateException::class.java) { LocalArchive.export(old, ByteArrayOutputStream()) }
        old.put("phone-todo-data/meals/meals.json", """{"version":1,"records":[{"localImageName":"../../unsafe.jpg"}]}""")
        assertThrows(IllegalStateException::class.java) { LocalArchive.export(old, ByteArrayOutputStream()) }
    }

    @Test fun interruptedCommitOnlyRollsBackItsOwnFiles() {
        val root = folder.newFolder()
        val id = UUID.randomUUID().toString()
        root.put(".toolbox-install/id", id)
        root.put(".staging-$id/phone-todo-data/data.json", "incomplete")
        root.put("phone-todo-data/.$id", "")
        root.put("phone-todo-data/data.json", "imported")
        root.put("plugins/reader/shelf", "preexisting")
        LocalArchive.recover(root)
        assertFalse(root.resolve(".staging-$id").exists())
        assertFalse(root.resolve("phone-todo-data").exists())
        assertEquals("preexisting", root.resolve("plugins/reader/shelf").readText())
    }

    @Test fun checksForUndownloadedBooksBeforeCreatingAnArchive() {
        val root = folder.newFolder()
        val id = MessageDigest.getInstance("SHA-256").digest("book".toByteArray()).toHexString()
        root.put("plugins/reader/shelf", """{"v":1,"books":{"$id":{"id":"$id"}},"revisions":{"$id":"abc"},"cached":[]}""")
        assertThrows(IllegalStateException::class.java) { LocalArchive.checkExport(root) }
        root.put("plugins/reader/b-$id", "book")
        LocalArchive.checkExport(root)
    }
}
