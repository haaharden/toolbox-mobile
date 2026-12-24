package com.self.phonetodo

import java.io.File
import org.junit.Assert.*
import org.junit.Test

/** Each layer may use itself and the specified earlier layers only. */
class ArchitectureGuardTest {
    private val pure = setOf("core", "model", "domain")
    private val allowed = linkedMapOf(
        "core" to emptySet(),
        "model" to setOf("core"),
        "domain" to setOf("core", "model"),
        "permission" to emptySet(),
        "data" to pure,
        "coordinators" to (pure + "data"),
        "sync" to (pure + "data"),
        "reminder" to (pure + setOf("data", "permission")),
        "overlay" to (pure + setOf("data", "reminder")),
        "service" to setOf("model", "reminder"),
        "focus" to (pure + setOf("coordinators", "data", "overlay", "reminder")),
        "widget" to pure,
        "ui" to (pure + setOf("coordinators", "permission")),
    )

    // Include qualified usages as well as imports and aliases. A serialized name is not an import.
    private val own = Regex("""(?<!")\bcom\.self\.phonetodo\.(\w+|\*)""")
    private val platform = Regex("""(?<![."])\bandroidx?\.""")
    private val compose = Regex("""(?<![."])\bandroidx\.compose\.""")

    private fun violations(layer: String, source: String): Set<String> {
        val permitted = allowed.getValue(layer)
        val deps = own.findAll(source).map { it.groupValues[1] }.toMutableSet()
        deps.removeAll(permitted + setOf(layer, "BuildConfig", "R"))
        if (layer in pure && platform.containsMatchIn(source)) deps.add("Android")
        if (layer == "coordinators" && compose.containsMatchIn(source)) deps.add("Compose")
        return deps
    }

    @Test fun sourcePackages_haveZeroDependencyCycles_andRespectLayerBoundaries() {
        // Prove acyclicity of the policy itself, including edges not used yet.
        val earlier = mutableSetOf<String>()
        for ((layer, deps) in allowed) {
            assertTrue("$layer -> $deps", earlier.containsAll(deps))
            earlier.add(layer)
        }
        val root = File("src/main/kotlin/com/self/phonetodo")
        assertTrue(root.absolutePath, root.isDirectory)
        val errors = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        for (file in root.walkTopDown().filter { it.isFile && it.extension == "kt" }) {
            val rel = file.relativeTo(root).invariantSeparatorsPath
            val dir = rel.substringBeforeLast('/', "")
            val source = file.readText()
            val pkg = if (dir.isEmpty()) "com.self.phonetodo" else "com.self.phonetodo." + dir.replace('/', '.')
            if (source.lineSequence().none { it.trim() == "package $pkg" }) errors.add("$rel: expected $pkg")
            if (dir.isEmpty()) continue // plugin assembly; no other layer may import this package
            val layer = dir.substringBefore('/')
            seen.add(layer)
            val bad = violations(layer, source)
            if (bad.isNotEmpty()) errors.add("$rel -> $bad")
        }
        assertEquals(allowed.keys, seen)
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
    }

    @Test fun shortcutsCannotBypassThePorts() {
        assertEquals(setOf("data", "focus", "MainActivity"), violations("ui", """
            import com.self.phonetodo.focus.FocusRepository as Focus
            import com.self.phonetodo.MainActivity
            val x: com.self.phonetodo.data.TodoRepository
        """))
        assertEquals(setOf("Android"), violations("domain", "  import android.app.Application"))
        assertEquals(setOf("Android"), violations("model", "val value: android.os.Bundle"))
        assertEquals(setOf("Compose"), violations("coordinators", "import androidx.compose.runtime.*"))
        assertEquals(setOf("Compose"), violations("coordinators", "@androidx.compose.runtime.Composable"))
    }
}
