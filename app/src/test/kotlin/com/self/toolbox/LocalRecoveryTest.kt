package com.self.toolbox

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNoException
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalRecoveryTest {
    @get:Rule val temp = TemporaryFolder()
    private val files by lazy { temp.newFolder("files") }
    private val backup by lazy { temp.newFolder("noBackup") }
    private val live get() = File(files, "phone-todo-data")
    private val store get() = File(backup, "local-recovery")
    private val journal get() = File(files, ".local-recovery-switch")
    private var onValidate: (File) -> Unit = {}
    private val engine by lazy {
        LocalRecovery(files, backup, "1.2.3") { parent, _ ->
            check(parent != files)
            check(File(parent, "phone-todo-data/data.json").readText().startsWith("{"))
            onValidate(parent)
        }
    }

    private fun write(value: String = "{}") {
        live.mkdirs()
        File(live, "data.json").writeText(value)
    }

    private fun payload(point: RestorePoint) = File(store, "${point.id}/phone-todo-data")
    private fun fails(block: () -> Unit) { assertThrows(Exception::class.java) { block() } }

    @Test fun roundTripIncludesAttachmentsAndEmptyDirectoriesOnlyWithinPlugin() {
        write()
        val bytes = ByteArray(150000) { it.toByte() }
        val photo = File(live, "附件/nested/pic.bin")
        photo.parentFile!!.mkdirs()
        photo.writeBytes(bytes)
        File(live, "empty").mkdir()
        val secret = File(files, "credentials").apply { writeText("private") }
        File(backup, "focus").writeText("outside")
        val point = engine.create("upgrade")
        assertEquals(2, point.files)
        assertEquals(150002L, point.bytes)
        assertEquals("upgrade", point.kind)
        assertEquals("1.2.3", point.version)
        assertEquals(listOf(point), engine.list())
        assertEquals(point, engine.verify(point.id))
        live.deleteRecursively()
        secret.writeText("new")
        engine.restore(point.id)
        assertArrayEquals(bytes, photo.readBytes())
        assertTrue(File(live, "empty").isDirectory)
        assertEquals("new", secret.readText())
        assertEquals("outside", File(backup, "focus").readText())
        assertEquals(listOf(point), engine.list())
        engine.remove(point.id)
        assertTrue(engine.list().isEmpty())
        assertArrayEquals(bytes, photo.readBytes())
    }

    @Test fun detectsMissingExtraRenamedAndSameSizeChangesAndDamagedManifest() {
        write()
        File(live, "a").writeText("abc")
        val point = engine.create()
        val dir = payload(point)
        val a = File(dir, "a")
        a.delete()
        fails { engine.verify(point.id) }
        File(dir, "b").writeText("abc")
        fails { engine.verify(point.id) }
        a.writeText("abc")
        fails { engine.verify(point.id) }
        File(dir, "b").delete()
        a.writeText("xyz")
        fails { engine.restore(point.id) }
        assertEquals("abc", File(live, "a").readText())
        a.writeText("abc")
        assertEquals(point, engine.verify(point.id))
        File(dir.parentFile, "manifest").appendText(" ")
        fails { engine.verify(point.id) }
        fails { engine.restore(point.id) }
    }

    @Test fun rejectsTraversalAndUnknownKinds() {
        write()
        val point = engine.create()
        for (id in listOf("", "..", "../${point.id}", "${point.id}/.", live.absolutePath, "..\\x")) {
            fails { engine.verify(id) }
            fails { engine.restore(id) }
            fails { engine.remove(id) }
        }
        fails { engine.create("other") }
        assertEquals(point, engine.verify(point.id))
    }

    @Test fun rejectsLinksWithoutTouchingTheirTargets() {
        write()
        val point = engine.create()
        val outside = File(files, "private").apply { writeText("private") }
        val link = File(live, "link")
        try {
            Files.createSymbolicLink(link.toPath(), outside.toPath())
        } catch (e: IOException) {
            assumeNoException(e)
        } catch (e: UnsupportedOperationException) {
            assumeNoException(e)
        }
        fails { engine.create() }
        fails { engine.restore(point.id) }
        Files.move(link.toPath(), File(payload(point), "link").toPath())
        fails { engine.verify(point.id) }
        assertEquals("private", outside.readText())
    }

    @Test fun refusesMissingEmptyInvalidAndRacingSourcesWithoutPublishing() {
        fails { engine.create() }
        live.mkdir()
        fails { engine.create("upgrade") }
        write("")
        fails { engine.create() }
        write("broken")
        fails { engine.create("upgrade") }
        write()
        onValidate = { write("{ }") }
        fails { engine.create() }
        assertTrue(engine.list().isEmpty())
    }

    @Test fun preservesCorruptPriorBytesIndependentlyButNeverVerifiesThem() {
        write()
        val target = engine.create()
        write("broken")
        File(live, "attachment").writeText("previous")
        engine.restore(target.id)
        val prior = engine.list().single { it.kind == "before-restore" }
        assertEquals("{}", File(live, "data.json").readText())
        assertFalse(File(live, "attachment").exists())
        engine.remove(target.id)
        assertEquals("broken", File(payload(prior), "data.json").readText())
        assertEquals("previous", File(payload(prior), "attachment").readText())
        fails { engine.verify(prior.id) }
        fails { engine.restore(prior.id) }
        assertEquals("{}", File(live, "data.json").readText())
    }

    @Test fun stagedValidationFailureAndSnapshotRaceLeaveLiveUntouched() {
        write()
        val target = engine.create()
        write("{ }")
        onValidate = { if (it.parentFile == files) error("invalid staging") }
        fails { engine.restore(target.id) }
        assertEquals(listOf(target), engine.list())
        onValidate = { if (it.parentFile == files) File(payload(target), "data.json").writeText("{  }") }
        fails { engine.restore(target.id) }
        assertEquals("{ }", File(live, "data.json").readText())
        assertFalse(journal.exists())
    }

    @Test fun automaticPointCanRollBackSuccessfulRestore() {
        write()
        val target = engine.create()
        write("{ }")
        engine.restore(target.id)
        val prior = engine.list().single { it.kind == "before-restore" }
        engine.restore(prior.id)
        assertEquals("{ }", File(live, "data.json").readText())
        assertEquals(3, engine.list().size)
    }

    private fun interrupt(commit: Boolean) {
        write()
        val target = engine.create()
        write("{ }")
        val prior = engine.create("before-restore")
        journal.mkdir()
        val body = """{"target":"${target.id}","previous":"${prior.id}"}""".toByteArray()
        File(journal, "switch").writeBytes(MessageDigest.getInstance("SHA-256").digest(body) + body)
        val staged = File(journal, "phone-todo-data")
        payload(target).copyRecursively(staged)
        Files.move(live.toPath(), File(journal, "old").toPath())
        if (commit) Files.move(staged.toPath(), live.toPath())
    }

    @Test fun interruptionBetweenRenamesRollsBackIdempotently() {
        interrupt(false)
        assertFalse(live.exists())
        engine.recoverInterrupted()
        engine.recoverInterrupted()
        assertEquals("{ }", File(live, "data.json").readText())
        assertFalse(journal.exists())
    }

    @Test fun interruptedAfterCommitKeepsNewTreeAndIndependentPrior() {
        interrupt(true)
        engine.recoverInterrupted()
        assertEquals("{}", File(live, "data.json").readText())
        assertFalse(journal.exists())
        val prior = engine.list().single { it.kind == "before-restore" }
        assertEquals(prior, engine.verify(prior.id))
    }

    @Test fun sweepsOnlyOwnedCopiesInMaintenanceAfterRollback() {
        interrupt(false)
        val staged = Files.createTempDirectory(files.toPath(), ".restore-").toFile()
        val fresh = Files.createTempDirectory(store.toPath(), ".new-").toFile()
        val retired = File(files, ".retired-${java.util.UUID.randomUUID()}").apply { mkdir() }
        val removed = File(store, ".removed-${java.util.UUID.randomUUID()}").apply { mkdir() }
        File(retired, "old").mkdir()
        File(retired, "old/data.json").writeText("{ }")
        File(fresh, "phone-todo-data").mkdir()
        File(fresh, "phone-todo-data/partial").writeText("partial")
        File(removed, "manifest").writeText("partial")
        val keep = listOf(File(files, ".restore-other"), File(files, ".new-123"),
            File(store, ".removed-123"), File(store, ".new-123"), File(store, ".restore-123"))
        keep.forEach { assertTrue(it.mkdir()) }
        File(store, ".new-123/unexpected").writeText("private")
        val points = engine.list()
        val orphans = listOf(staged, fresh, retired, removed)
        assertTrue(orphans.all { it.exists() })
        engine.recoverInterrupted()
        assertTrue(orphans.none { it.exists() })
        assertTrue(keep.all { it.exists() })
        assertEquals("{ }", File(live, "data.json").readText())
        assertEquals(points, engine.list())
    }

    @Test fun noSweepDuringUpgradeOrWhenLiveDataIsMissingOrEmpty() {
        write()
        val orphan = Files.createTempDirectory(files.toPath(), ".restore-").toFile()
        live.copyRecursively(File(orphan, "phone-todo-data"))
        val point = engine.create("upgrade")
        engine.verify(point.id)
        engine.remove(point.id)
        assertTrue(orphan.exists())
        live.deleteRecursively()
        engine.recoverInterrupted()
        write("")
        engine.recoverInterrupted()
        assertEquals("{}", File(orphan, "phone-todo-data/data.json").readText())
    }

    @Test fun brokenEntryDoesNotHideIndependentPoints() {
        write()
        val good = engine.create()
        val broken = engine.create()
        val manifest = File(payload(broken).parentFile, "manifest")
        assertTrue(manifest.delete())
        assertTrue(manifest.mkdir())
        if (File.separatorChar == '/') File(store, "invalid\\name").mkdir()
        assertEquals(listOf(good), engine.list())
        fails { engine.verify(broken.id) }
    }

    @Test fun linkedOrphansAndBrokenPointsAreIsolated() {
        write()
        val point = engine.create()
        val orphan = Files.createTempDirectory(store.toPath(), ".new-").toFile()
        val tree = File(orphan, "phone-todo-data").apply { mkdir() }
        val sibling = File(tree, "a").apply { writeText("keep") }
        val links = listOf(File(tree, "z"), File(files, ".restore-123"), File(store, "a".repeat(32)))
        try {
            try {
                links.forEach { Files.createSymbolicLink(it.toPath(), live.toPath()) }
            } catch (e: IOException) {
                assumeNoException(e)
            } catch (e: UnsupportedOperationException) {
                assumeNoException(e)
            }
            val other = Files.createTempDirectory(store.toPath(), ".new-").toFile()
            engine.recoverInterrupted()
            assertFalse(other.exists())
            assertTrue(links.all { Files.isSymbolicLink(it.toPath()) })
            assertEquals("keep", sibling.readText())
            assertEquals("{}", File(live, "data.json").readText())
            assertEquals(listOf(point), engine.list())
            fails { engine.verify(links.last().name) }
        } finally {
            links.filter { Files.isSymbolicLink(it.toPath()) }.forEach { Files.delete(it.toPath()) }
        }
    }

    @Test fun ambiguousSwitchFailsClosedWithoutDeletingEitherTree() {
        interrupt(false)
        val orphan = Files.createTempDirectory(store.toPath(), ".new-").toFile()
        write("unexpected")
        fails { engine.recoverInterrupted() }
        assertTrue(orphan.exists())
        assertEquals("unexpected", File(live, "data.json").readText())
        assertEquals("{ }", File(journal, "old/data.json").readText())
    }
}
