package dev.hyprlauncher.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Path

class LuaEvaluatorTest {
    private val engine = LuaEvaluator()
    private val setup = "local launcher = require('launcher'); launcher.setup({api_version = 1})"

    private fun bundle(init: String, vararg modules: Pair<String, String>): ConfigBundle =
        ConfigBundle.fromFiles((mapOf("init.lua" to init) + modules).mapValues { it.value.encodeToByteArray() })

    private fun diagnose(init: String, vararg modules: Pair<String, String>): Diagnostic =
        assertThrows(ConfigException::class.java) { engine.evaluate(bundle(init, *modules)) }.diagnostic

    @Test fun examplesProduceDistinctSnapshots() {
        val root = Path.of(System.getProperty("examples.dir"))
        val midnight = engine.evaluate(ConfigBundle.readDirectory(root.resolve("midnight")))
        val paper = engine.evaluate(ConfigBundle.readDirectory(root.resolve("paper")))
        assertEquals(Font.MONOSPACE, midnight.theme.font)
        assertEquals(Font.SERIF, paper.theme.font)
        assertEquals(DockPosition.BOTTOM, midnight.dock?.position)
        assertEquals(DockPosition.TOP, paper.dock?.position)
        assertEquals(Anchor.CENTER, paper.widgets.first().position)
        assertNotEquals(midnight.theme.background, paper.theme.background)
        assertNotNull(paper.wallpaper)
    }

    @Test fun lua54ValuesAndModuleCaching() {
        val init = """
            local launcher = require("launcher")
            local x <const> = 7 // 2
            local a = require("modules.palette")
            assert(a == require("modules.palette"))
            launcher.setup({api_version = launcher.api_version, general = {gaps_in = x},
                decoration = {foreground = a.foreground}})
            launcher.dock.create({apps = {}})
            launcher.bind("swipe_up", "app.launch:com.example.demo")
        """.trimIndent()
        val config = engine.evaluate(bundle(init, "modules/palette.lua" to "return {foreground = '#001122'}"))
        assertEquals(3, config.gapsIn)
        assertEquals(0xff001122L, config.theme.foreground)
        assertEquals(Action.Launch("com.example.demo"), config.bindings[Gesture.SWIPE_UP])
    }

    @Test fun syntaxDiagnosticIncludesModuleAndLine() {
        val error = diagnose("require('modules.bad')", "modules/bad.lua" to "\nlocal =")
        assertEquals(SourceLocation("modules/bad.lua", 2), error.location)
    }

    @Test fun dispatcherDiagnosticUsesDeclarationLocation() {
        val error = diagnose("$setup\nrequire('modules.gestures')",
            "modules/gestures.lua" to "\nlocal launcher = require('launcher')\nlauncher.bind('swipe_up', 'workspce.next')")
        assertEquals(SourceLocation("modules/gestures.lua", 3), error.location)
        assertTrue(error.message.contains("workspce.next"))
        assertNotNull(error.suggestion)
    }

    @Test fun validatesFieldsAndTypes() {
        val cases = listOf(
            "$setup; launcher.widget.create({type='clock'})" to "widget.id",
            "$setup; launcher.widget.create({id='x', type='meter'})" to "widget.type",
            "$setup; launcher.widget.create({id='x', type='clock', font_size='48'})" to "widget.font_size",
            "require('launcher').setup({api_version=1, decoration={background='#zzzzzz'}})" to "decoration.background",
            "require('launcher').setup({api_version=1, general={layout='freeform'}})" to "general.layout",
            "require('launcher').setup({api_version=1, wallpaper={path='assets/wallpapers/missing.png'}})" to "wallpaper.path",
            "$setup; launcher.dock.create({apps={'not a package'}})" to "dock.apps",
            "$setup; launcher.widget.create({id='x', type='clock', format='HH:mm:ss'})" to "minute precision",
            "$setup; launcher.widget.create({id='x', type='battery', format='100%'})" to "{percentage}",
        )
        for ((script, expected) in cases) {
            val diagnostic = diagnose(script)
            assertTrue(diagnostic.message, diagnostic.message.contains(expected))
        }
    }

    @Test fun enforcesApiVersion() {
        assertTrue(diagnose("").message.contains("Missing launcher.setup"))
        assertTrue(diagnose("require('launcher').setup({})").message.contains("api_version"))
        assertTrue(diagnose("require('launcher').setup({api_version=2})").message.contains("Unsupported"))
    }

    @Test fun rejectsUnimplementedMethodsAndCallbacks() {
        assertTrue(diagnose("$setup; launcher.workspace.next()").message.contains("launcher.workspace"))
        assertTrue(diagnose("$setup; launcher.bind('double_tap', function() end)").message.contains("function"))
        assertTrue(diagnose("$setup; launcher.setup = false").message.contains("read-only"))
    }

    @Test fun rejectsDuplicateRegistrations() {
        val widget = "launcher.widget.create({id='x',type='clock'})"
        assertTrue(diagnose("$setup; $widget; $widget").message.contains("Duplicate widget"))
        val bind = "launcher.bind('swipe_up','drawer.toggle')"
        assertTrue(diagnose("$setup; $bind; $bind").message.contains("Duplicate binding"))
        assertTrue(diagnose("$setup; launcher.dock.create({apps={}}); launcher.dock.create({apps={}})").message.contains("one dock"))
    }

    @Test(timeout = 5000) fun loopsAbortAndNextStateWorks() {
        val entryPoint = diagnose("while true do end")
        assertTrue(entryPoint.message.contains("execution limit"))
        assertEquals(SourceLocation("init.lua", 1), entryPoint.location)
        val module = diagnose("require('modules.loop')", "modules/loop.lua" to "while true do end")
        assertTrue(module.message.contains("execution limit"))
        assertEquals(SourceLocation("modules/loop.lua", 1), module.location)
        assertEquals(Theme(), engine.evaluate(bundle(setup)).theme)
    }

    @Test(timeout = 5000) fun recursionAborts() {
        assertTrue(diagnose("local function f() return 1 + f() end; f()").message.contains("call depth limit"))
    }

    @Test(timeout = 5000) fun heapBudgetAppliesInsideNativeLibraries() {
        assertTrue(diagnose("local s = string.rep('x', 9 * 1024 * 1024)").message.contains("memory budget"))
        assertTrue(diagnose("local t = {}; for n = 1, 200000 do t[n] = string.rep('x', 128) .. n end").message.contains("memory budget"))
        assertEquals(Theme(), engine.evaluate(bundle(setup)).theme)
    }

    @Test fun environmentOmitsFilesystemShellReflectionAndEscapeTools() {
        val unavailable = listOf("io.open('/data/local/tmp/test')", "os.execute('true')", "loadfile('init.lua')",
            "dofile('init.lua')", "luajava.bindClass('java.lang.System')", "debug.getregistry()", "package.loadlib('x','y')",
            "load('return 1')()", "coroutine.create(function() end)", "pcall(function() end)", "string.dump(function() end)")
        for (script in unavailable) assertTrue(script, diagnose(script).message.contains("nil"))
        assertEquals(Theme(), engine.evaluate(bundle("assert(string.find('a+b','a+b')); $setup")).theme)
    }

    @Test fun refusesUnauthorizedAndCyclicImports() {
        listOf("../secret", "/system/build.prop", "a..b").forEach { name ->
            assertTrue(diagnose("require('$name')").message.contains("Invalid configuration module"))
        }
        assertTrue(diagnose("require('init')").message.contains("entry point"))
        assertTrue(diagnose("require('unknown')").message.contains("unknown.lua"))
        assertTrue(diagnose("require('a')", "a.lua" to "require('b')", "b.lua" to "require('a')").message.contains("Circular"))
    }

    @Test fun rejectsBytecodeAtBothEntryPoints() {
        val invalid = byteArrayOf(27, 76, 117, 97, 84, 0, -1)
        for (files in listOf(
            mapOf("init.lua" to invalid),
            mapOf("init.lua" to "require('binary')".encodeToByteArray(), "binary.lua" to invalid),
        )) {
            val error = assertThrows(ConfigException::class.java) { engine.evaluate(ConfigBundle.fromFiles(files)) }
            assertTrue(error.message.orEmpty().contains("binary"))
        }
    }

    @Test fun rejectsInvalidBoundaryValuesAndCleansUp() {
        listOf(
            "error({})" to "Invalid response",
            "require('launcher').setup(nil)" to "argument",
            "require('launcher').setup({api_version=0/0})" to "finite",
            "$setup; local t = {}; t.self = t; launcher.dock.create(t)" to "cyclic",
            "$setup; launcher.dock.create({apps={[2]='com.example.app'}})" to "contiguous",
            "$setup; launcher.widget.create({id='\\255',type='clock'})" to "UTF-8",
        ).forEach { (script, expected) -> assertTrue(script, diagnose(script).message.contains(expected)) }
        assertEquals(Theme(), engine.evaluate(bundle(setup)).theme)
    }
}
