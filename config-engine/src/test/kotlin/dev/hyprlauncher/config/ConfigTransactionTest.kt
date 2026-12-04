package dev.hyprlauncher.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ConfigTransactionTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun source(color: String) =
        "require('launcher').setup({api_version=1, decoration={background='$color'}})"

    private fun theme(color: String): ConfigBundle = ConfigBundle.fromFiles(mapOf("init.lua" to source(color).encodeToByteArray()))

    @Test fun reloadCommitsAndInvalidDraftSurvivesRestart() {
        val store = ConfigStore(temporary.root.toPath())
        val session = ConfigSession(store) { _, _ -> Unit }
        assertNull(session.restore().active)
        assertEquals(0xff112233L, session.install { theme("#112233") }.active?.config?.theme?.background)
        val draft = store.working.resolve("init.lua")
        Files.writeString(draft, source("#ffeecd"))
        val second = session.reload()
        assertEquals(0xffffeecdL, second.active?.config?.theme?.background)
        Files.writeString(draft, "while true do end")
        val failed = session.reload()
        assertSame(second.active, failed.active)
        assertTrue(failed.diagnostic?.message.orEmpty().contains("execution limit"))
        val restarted = ConfigSession(store) { _, _ -> Unit }
        assertEquals(second.active, restarted.restore().active)
        assertEquals(second.active, restarted.reload().active)
        assertEquals("while true do end", Files.readString(draft))
    }

    @Test fun invalidImportAndAssetPreparationRetainWorkingFiles() {
        val store = ConfigStore(temporary.root.toPath())
        val session = ConfigSession(store) { config, _ ->
            if (config.theme.background == 0xff000000L) throw ConfigException(Diagnostic("Asset decoding failed"))
        }
        val valid = session.install { theme("#112233") }
        val rules = session.install { theme("#invalid") }
        val asset = session.install { theme("#000000") }
        assertSame(valid.active, rules.active)
        assertSame(valid.active, asset.active)
        assertEquals("Asset decoding failed", asset.diagnostic?.message)
        assertEquals(source("#112233"), Files.readString(store.working.resolve("init.lua")))
    }

    @Test fun concurrentRequestsCommitOnlyWholeCandidates() {
        val store = ConfigStore(temporary.root.toPath())
        val counter = AtomicInteger()
        val session = ConfigSession(store) { config, _ -> counter.incrementAndGet(); config.theme.background }
        val executor = Executors.newFixedThreadPool(6)
        try {
            val jobs = (1..30).map { value ->
                executor.submit<ConfigState<Long>> { session.install { theme("#%06x".format(value)) } }
            }
            jobs.forEachIndexed { index, job ->
                val result = job.get(15, TimeUnit.SECONDS)
                assertNull(result.diagnostic)
                assertEquals(0xff000001L + index, result.active?.prepared)
            }
            val active = session.reload().active
            assertEquals(active, ConfigSession(store) { config, _ -> config.theme.background }.restore().active)
            assertEquals(30, counter.get())
        } finally {
            executor.shutdownNow()
        }
    }

    @Test fun repeatedReloadsReuseOnlyCommittedSnapshotAndReplaceRegistrations() {
        val store = ConfigStore(temporary.root.toPath())
        val prepared = AtomicInteger()
        val session = ConfigSession(store) { _, _ -> prepared.incrementAndGet() }
        val first = session.install {
            ConfigBundle.fromFiles(mapOf("init.lua" to """
                local l = require("launcher")
                l.setup({api_version=1})
                l.widget.create({id="clock",type="clock"})
                l.bind("swipe_up","drawer.toggle")
            """.trimIndent().encodeToByteArray()))
        }
        repeat(20) { assertSame(first.active, session.reload().active) }
        val next = session.install { theme("#665544") }
        assertEquals(2, prepared.get())
        assertEquals(emptyList<Widget>(), next.active?.config?.widgets)
        assertEquals(emptyMap<Gesture, Action>(), next.active?.config?.bindings)
    }

    @Test fun emulatorIndependentFilesystemRoundTripAndInterruptedSwapRecovery() {
        val root = temporary.root.toPath()
        val store = ConfigStore(root)
        val session = ConfigSession(store) { _, _ -> Unit }
        session.install { theme("#aabbcc") }
        val export = ByteArrayOutputStream()
        assertNull(session.export { export }.diagnostic)
        val imported = ConfigBundle.readZip(export.toByteArray().inputStream())
        assertEquals(source("#aabbcc"), imported.bytes("init.lua")?.decodeToString())
        Files.move(store.working, root.resolve("config.previous"))
        assertNotNull(ConfigSession(store) { _, _ -> Unit }.restore().active)
        assertTrue(store.workingExists())
    }

    @Test fun rejectsUnsafeZipAndSymlinkInputs() {
        val cases = listOf("../init.lua", "/init.lua", "modules/../../../escape.lua", "modules\\escape.lua")
        for (path in cases) {
            assertThrows(path, ConfigException::class.java) { ConfigBundle.readZip(zip(path, "return true")) }
        }
        assertThrows(ConfigException::class.java) { ConfigBundle.readZip(zip("wrapped/init.lua", source("#aabbcc"))) }
        assertThrows(ConfigException::class.java) { ConfigBundle.readZip(zip("init.lua", " ".repeat(128 * 1024 + 1))) }
        val complete = zip("init.lua", source("#aabbcc")).readBytes()
        assertThrows(ConfigException::class.java) { ConfigBundle.readZip(complete.copyOf(complete.size - 1).inputStream()) }
        val working = Files.createDirectory(temporary.root.toPath().resolve("config"))
        val external = Files.createFile(temporary.root.toPath().resolve("outside.lua"))
        Files.createSymbolicLink(working.resolve("init.lua"), external)
        assertThrows(ConfigException::class.java) { ConfigBundle.readDirectory(working) }
    }

    @Test fun failedArchiveCommitRestoresThePreviousWorkingTree() {
        val root = temporary.root.toPath()
        val store = ConfigStore(root)
        val session = ConfigSession(store) { _, _ -> Unit }
        val initial = session.install { theme("#112233") }
        val lastGood = root.resolve("last-good.bundle")
        val saved = root.resolve("saved.zip")
        Files.move(lastGood, saved)
        val obstruction = Files.createDirectory(lastGood)
        Files.createFile(obstruction.resolve("blocker"))
        val failed = session.install { theme("#556677") }
        assertSame(initial.active, failed.active)
        assertNotNull(failed.diagnostic)
        assertEquals(source("#112233"), Files.readString(store.working.resolve("init.lua")))
        Files.delete(obstruction.resolve("blocker"))
        Files.delete(obstruction)
        Files.move(saved, lastGood)
        assertEquals(initial.active, ConfigSession(store) { _, _ -> Unit }.restore().active)
    }

    @Test fun restartRestoresTheAcceptedDeclarationsWithoutReexecutingLua() {
        val store = ConfigStore(temporary.root.toPath())
        val session = ConfigSession(store) { _, _ -> Unit }
        val snapshot = session.install {
            ConfigBundle.fromFiles(mapOf("init.lua" to """
                local launcher = require("launcher")
                launcher.setup({api_version = 1, general = {gaps_out = math.random(0, 48)}})
            """.trimIndent().encodeToByteArray()))
        }.active
        assertNotNull(snapshot)
        val restarted = ConfigSession(store, evaluate = { error("The accepted source should never run again") }) { _, _ -> Unit }
        assertEquals(snapshot, restarted.restore().active)
        assertEquals(snapshot, restarted.reload().active)
    }

    private fun zip(name: String, value: String): InputStream {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry(name))
            zip.write(value.encodeToByteArray())
            zip.closeEntry()
        }
        return output.toByteArray().inputStream()
    }
}
