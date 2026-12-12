package com.self.toolbox

import com.self.toolbox.pluginapi.cloudHash
import java.io.File
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CloudSelectionTest {
    @get:Rule val folder = TemporaryFolder()
    private val owner = cloudHash("syntheticA".toByteArray())
    private val other = cloudHash("syntheticB".toByteArray())
    private fun restart(selection: Selection): Selection {
        val file = File(folder.root, "settings.json")
        file.atomic(wire.encodeToString(selection))
        return wire.decodeFromString<Selection>(file.readText()).validated()
    }

    @Test fun selectionAndDisableSurviveRestartWithoutAutomaticallyEnablingOthers() {
        val chosen = restart(Selection().login(owner, null).select(setOf("todo", "meals")))
        assertEquals(setOf("todo", "meals"), chosen.enabled)
        assertEquals(setOf("meals"), restart(chosen.select(setOf("meals"))).enabled)
        assertTrue(restart(chosen.select(emptySet())).enabled.isEmpty())
    }

    @Test fun sameAccountKeepsSelectionButSwitchAndDisconnectRequireConsent() {
        val chosen = restart(Selection().login(owner, "sealed").select(setOf("meals", "habits")))
        val same = restart(chosen.login(owner, null))
        assertEquals(chosen.enabled, same.enabled)
        assertFalse(same.switching)
        val next = restart(same.login(other, null))
        assertTrue(next.enabled.isEmpty())
        assertTrue(next.switching)
        assertFalse(next.select(setOf("meals")).switching)
        val offline = restart(chosen.disconnect())
        assertNull(offline.hint)
        assertFalse(offline.connected)
        assertTrue(offline.enabled.isEmpty())
        assertTrue(offline.login(owner, null).enabled.isEmpty())
    }

    @Test fun validatesAccountBindingAndLimitsEnabledGroups() {
        assertThrows(CloudCorruption::class.java) { restart(Selection(connected = true)) }
        assertThrows(CloudCorruption::class.java) { restart(Selection("../x", true)) }
        assertEquals(setOf("todo"), restart(Selection(owner, true, setOf("todo", "../x"))).enabled)
        assertTrue(restart(Selection(owner, true, setOf("retired"))).enabled.isEmpty())
        assertEquals(setOf("todo", "habits", "meals"), restart(Selection(owner, true, setOf("retired", "habits", "todo", "meals"))).enabled)
        assertTrue(restart(Selection(owner, false, setOf("todo"))).enabled.isEmpty())
    }
}
