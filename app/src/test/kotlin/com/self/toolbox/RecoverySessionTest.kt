package com.self.toolbox

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RecoverySessionTest {
    @get:Rule val tmp = TemporaryFolder()
    private val files by lazy { tmp.newFolder("files") }
    private val store by lazy { tmp.newFolder("store") }
    private val doc get() = File(files, "phone-todo-data/data.json")
    private var probes = 0
    private fun boot() = RecoverySession(files, store, "1.0") { it, report ->
        check(File(it, "phone-todo-data/data.json").readText().startsWith("{"))
        if (report != null) {
            probes++
            report(null)
        }
    }

    @Test fun barrierSurvivesRestartAndResumeDoesNotAffectLiveSession() {
        val host = boot()
        host.beforeInstall()
        doc.parentFile!!.mkdirs()
        doc.writeText("{}")
        host.request(false)
        assertThrows(Exception::class.java) { host.execute(LocalAction.CREATE) }
        val cold = boot()
        assertTrue(cold.maintenance)
        val p = cold.execute(LocalAction.CREATE).single()
        doc.writeText("bad")
        assertThrows(Exception::class.java) { cold.execute(LocalAction.RESTORE, "..") }
        assertThrows(Exception::class.java) { cold.execute(LocalAction.RESTORE, p.id) }
        cold.execute(LocalAction.VERIFY, p.id)
        assertEquals(1, cold.preview!!.changed)
        assertEquals(SqliteProbe(null), cold.preview!!.sqlite)
        assertEquals(2, cold.execute(LocalAction.RESTORE, p.id).size)
        assertEquals("{}", doc.readText())
        assertEquals(1, probes) // Preview only, not create or restore.
        val again = boot()
        assertTrue(again.maintenance)
        again.execute(LocalAction.LEAVE)
        assertThrows(Exception::class.java) { again.execute(LocalAction.RESTORE, p.id) }
        val normal = boot()
        assertFalse(normal.maintenance)
        assertTrue(normal.paused)
        normal.request(true)
        assertTrue(normal.paused)
        assertFalse(boot().paused)
    }

    @Test fun stalePreviewCannotReplaceNewerData() {
        doc.parentFile!!.mkdirs()
        doc.writeText("{}")
        val photo = File(doc.parentFile, "photo.jpg").apply { writeText("data") }
        boot().request(false)
        val safe = boot()
        val id = safe.execute(LocalAction.CREATE).single().id
        assertTrue(photo.renameTo(File(doc.parentFile, "another.jpg")))
        safe.execute(LocalAction.VERIFY, id)
        val diff = safe.preview!!
        assertEquals(listOf(1, 0, 1), listOf(diff.added, diff.changed, diff.removed))
        doc.writeText("newer")
        assertThrows(Exception::class.java) { safe.execute(LocalAction.RESTORE, id) }
        assertEquals("newer", doc.readText())
    }

    @Test fun cancelledInstallsAndLaterFailuresNeverEvictEarlierBackups() {
        doc.parentFile!!.mkdirs()
        doc.writeText("{}")
        boot().request(false)
        boot().execute(LocalAction.CREATE)
        boot().execute(LocalAction.LEAVE)
        val host = boot()
        repeat(3) { host.beforeInstall() }
        doc.writeText("broken")
        assertThrows(Exception::class.java) { host.beforeInstall() }
        host.request(false)
        assertEquals(listOf("manual", "upgrade", "upgrade", "upgrade"), boot().execute(LocalAction.LIST).map { it.kind }.sorted())
    }

    @Test fun missingModeMarkerDoesNotAllowStartupWithPartialSwitch() {
        File(files, ".local-recovery-switch").mkdir()
        val cold = boot()
        assertTrue(cold.maintenance)
        assertThrows(Exception::class.java) { cold.execute(LocalAction.LEAVE) }
        assertTrue(boot().maintenance)
    }
}
