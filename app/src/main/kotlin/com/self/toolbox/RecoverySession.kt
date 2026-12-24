package com.self.toolbox

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.concurrent.atomic.AtomicBoolean

internal enum class LocalAction { LIST, CREATE, VERIFY, RESTORE, REMOVE, LEAVE }

/** Process lifetime barrier: changing a marker never opens a live repository in this process. */
internal class RecoverySession(
    private val files: File, private val privateDir: File, version: String, validate: (File, ((Int?) -> Unit)?) -> Unit,
) {
    private val marker = File(privateDir, "local-recovery-mode")
    private val pause = File(privateDir, "sync-paused-after-recovery")
    private val store = LocalRecovery(files, privateDir, version, validate)
    private val busy = AtomicBoolean()
    private fun present(file: File) = !Files.notExists(file.toPath(), NOFOLLOW_LINKS)
    val maintenance = present(marker) || present(File(files, ".local-recovery-switch"))
    val paused = maintenance || present(pause)
    private var leaving = false
    var preview: RecoveryPreview? = null
        private set
    val inaccessible get() = store.inaccessible

    private inline fun <T> exclusive(block: () -> T): T {
        check(busy.compareAndSet(false, true))
        try { return block() } finally { busy.set(false) }
    }

    fun request(resume: Boolean) = exclusive {
        check(!maintenance)
        if (resume) {
            check(paused)
            Files.deleteIfExists(pause.toPath())
        } else marker.atomic("1")
        Unit
    }

    fun beforeInstall() = exclusive {
        check(!maintenance && !present(marker))
        val data = File(files, "phone-todo-data")
        if (present(data) && checkNotNull(data.list()).isNotEmpty()) {
            // An installer prompt is not evidence of an upgrade. Never evict
            // an earlier point just because an install was requested again.
            store.create("upgrade")
        }
    }

    fun execute(action: LocalAction, id: String = ""): List<RestorePoint> = exclusive {
        check(maintenance && !leaving)
        val confirmed = preview
        preview = null
        // Always reconcile before leaving. Never let the regular host seed an empty dataset.
        if (!present(marker)) marker.atomic("1")
        if (present(File(files, ".local-recovery-switch")) && !present(pause)) pause.atomic("1")
        store.recoverInterrupted()
        when (action) {
            LocalAction.LEAVE -> {
                Files.delete(marker.toPath())
                leaving = true
                return@exclusive emptyList()
            }
            LocalAction.LIST -> Unit
            LocalAction.CREATE -> store.create()
            LocalAction.VERIFY -> preview = store.preview(id)
            LocalAction.RESTORE -> {
                check(confirmed?.id == id)
                store.verify(id)
                pause.atomic("1")
                store.restore(id, checkNotNull(confirmed))
            }
            LocalAction.REMOVE -> store.remove(id)
        }
        store.list()
    }
}
