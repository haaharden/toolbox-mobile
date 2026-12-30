package com.self.toolbox

import java.io.File
import java.net.ProtocolException
import java.net.SocketTimeoutException
import kotlinx.coroutines.test.runTest
import okhttp3.Protocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolboxUnitTests {

    @Test
    fun `updater uses HTTP 1_1 and retries transient failures once`() = runTest {
        assertEquals(listOf(Protocol.HTTP_1_1), ToolboxUpdater.client.protocols)
        assertTrue(ToolboxUpdater.client.retryOnConnectionFailure)
        assertEquals(15_000, ToolboxUpdater.client.connectTimeoutMillis)
        assertEquals(35_000, ToolboxUpdater.client.readTimeoutMillis)
        var attempts = 0
        val result = ToolboxUpdater.retryNetwork {
            if (++attempts == 1) throw SocketTimeoutException("read timed out")
            "success"
        }
        assertEquals("success", result)
        assertEquals(2, attempts)

        attempts = 0
        val error = runCatching {
            ToolboxUpdater.retryNetwork {
                attempts++
                throw ProtocolException("Required SETTINGS preface not received\nextra detail")
            }
        }.exceptionOrNull()!!
        assertEquals(2, attempts)
        assertEquals("网络连接失败，请检查网络或代理设置（Required SETTINGS preface not received）", error.message)
        assertTrue(error.cause is ProtocolException)
    }

    @Test
    fun `update source uses the mobile repository and respects a custom value`() {
        val custom = decodeToolboxSettings("""{"githubUpdateRepo":"example/toolbox"}""")
        assertEquals("example/toolbox", custom.githubUpdateRepo)
        assertEquals("haaharden/toolbox-mobile", decodeToolboxSettings("{}").githubUpdateRepo)
    }

    @Test
    fun `updater ignores other app series and unpublished versions`() {
        val body = """[
            {"tag_name":"v2.8.2"},
            {"tag_name":"desktop-v3.0.0"},
            {"tag_name":"mobile-v1.1.0","draft":true},
            {"tag_name":"mobile-v1.0.0","prerelease":true},
            {"tag_name":"mobile-v1.0.0-rc.1"},
            {"tag_name":"mobile-v1.0"},
            {"tag_name":"mobile-v01.0.0"},
            {"tag_name":"mobile-v99999999999.0.0"}
        ]"""
        assertNull(ToolboxUpdater.selectRelease(body, "example/mobile", "0.1.0"))
    }

    @Test
    fun `highest stable mobile release supplies the version and matching apk`() {
        val body = """[
            {"tag_name":"v2.8.2","assets":[{"name":"old.apk","browser_download_url":"https://example.org/old.apk"}]},
            {"tag_name":"mobile-v0.10.0","assets":[{"name":"next.apk","browser_download_url":"https://github.com/example/mobile/releases/download/mobile-v0.10.0/next.apk"}]},
            {"tag_name":"mobile-v0.9.0"}
        ]"""
        fun check(current: String) = requireNotNull(ToolboxUpdater.selectRelease(body, "example/mobile", current))
        val release = check("0.9.0")
        assertEquals("0.10.0", release.versionName)
        assertEquals("https://github.com/example/mobile/releases/download/mobile-v0.10.0/next.apk", release.apkDownloadUrl)
        assertTrue(release.isNewer)
        assertFalse(check("0.10.0").isNewer)
        assertFalse(check("1.0.0").isNewer)
    }

    @Test
    fun `updater ignores pi-host-latest tags when checking mobile APK updates`() {
        val body = """[
            {
              "tag_name": "pi-host-latest",
              "prerelease": true,
              "html_url": "https://github.com/haaharden/toolbox-mobile/releases/tag/pi-host-latest",
              "assets": [{"name": "host.js", "browser_download_url": "https://github.com/haaharden/toolbox-mobile/releases/download/pi-host-latest/host.js"}]
            },
            {
              "tag_name": "mobile-v0.2.1",
              "prerelease": false,
              "body": "v0.2.1 release",
              "assets": [{"name": "ToolboxNext-0.2.1.apk", "browser_download_url": "https://github.com/haaharden/toolbox-mobile/releases/download/mobile-v0.2.1/ToolboxNext-0.2.1.apk"}]
            }
        ]"""
        val from020 = requireNotNull(ToolboxUpdater.selectRelease(body, "haaharden/toolbox-mobile", "0.2.0"))
        assertEquals("0.2.1", from020.versionName)
        assertTrue(from020.isNewer)
    }

    @Test
    fun `service registry initializes lazily and respects enablement`() {
        var enabled = true
        var factoryCalls = 0
        val registry = DefaultToolboxServiceRegistry(isPluginEnabled = { enabled })

        registry.registerLazy(CharSequence::class.java, ownerPluginId = "demo") {
            factoryCalls++
            "lazy-service"
        }

        assertEquals(0, factoryCalls)
        assertEquals("lazy-service", registry.find(CharSequence::class.java))
        assertEquals(1, factoryCalls)
        assertEquals("lazy-service", registry.find(CharSequence::class.java))
        assertEquals(1, factoryCalls)

        enabled = false
        assertNull(registry.find(CharSequence::class.java))

        enabled = true
        registry.unregisterOwnedBy("demo")
        assertNull(registry.find(CharSequence::class.java))
    }

    @Test
    fun `architecture guardrail - app host has zero legacy plugin imports`() {
        val appSrc = File(findProjectRoot(), "app/src/main/kotlin")
        assertTrue("app source root exists", appSrc.isDirectory)
        appSrc.walkTopDown().filter { it.extension == "kt" }.forEach { file ->
            val text = file.readText()
            assertFalse("${file.name} must not import plugin-zai", text.contains("import com.self.zai"))
            assertFalse("${file.name} must not import plugin-todo", text.contains("import com.self.phonetodo"))
        }
    }

    @Test fun maintenanceShortcutUsesIsolatedEntryNotTheNormalLauncher() {
        val main = File(findProjectRoot(), "app/src/main")
        val shortcut = File(main, "res/xml/recovery_shortcut.xml").readText()
        val name = "com.self.toolbox.RecoveryEntryActivity"
        assertTrue(shortcut.contains("android:targetClass=\"$name\""))
        val entry = File(main, "AndroidManifest.xml").readText().substringAfter("android:name=\"$name\"").substringBefore("/>")
        assertTrue(entry.contains("android:process=\":recoveryEntry\""))
        assertTrue(entry.contains("android:exported=\"true\""))
        assertFalse(File(main, "AndroidManifest.xml").readText().contains("android.intent.action.SEND"))
    }

    private fun findProjectRoot(): File {
        var dir = File(System.getProperty("user.dir") ?: ".").canonicalFile
        repeat(4) {
            if (File(dir, "settings.gradle.kts").exists()) return dir
            dir = dir.parentFile ?: return dir
        }
        return dir
    }
}
