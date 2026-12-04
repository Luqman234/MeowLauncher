package dev.hyprlauncher

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import dev.hyprlauncher.config.Font
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.file.Files
import java.nio.file.StandardCopyOption

@RunWith(AndroidJUnit4::class)
class LauncherInstrumentedTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val app get() = context.applicationContext as LauncherApplication

    @Test fun homeIntentResolvesAndRecoverySurvivesOrientationAndRecreation() {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(context.packageName)
        @Suppress("DEPRECATION")
        val home = context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        assertEquals(MainActivity::class.java.name, home?.activityInfo?.name)
        openRecovery()
        compose.runOnUiThread { compose.activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        compose.waitUntil(20_000) {
            compose.activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        }
        compose.onNodeWithText("Close recovery").assertIsDisplayed()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("Close recovery").assertIsDisplayed()
        compose.runOnUiThread { compose.activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
    }

    @Test fun discoversSearchesLaunchesAndHandlesMissingApps() {
        compose.waitUntil(30_000) { app.catalog.apps.value.any { it.packageName == "com.android.settings" } }
        val settings = app.catalog.apps.value.first { it.packageName == "com.android.settings" }
        compose.runOnUiThread {
            val stale = settings.copy(component = ComponentName("dev.hyprlauncher.missing", "dev.hyprlauncher.missing.Main"))
            assertFalse(app.catalog.launch(stale))
        }

        compose.onNodeWithText("Apps").performClick()
        compose.onNodeWithText("Search apps").performTextInput("unmatched-hyprlauncher-test")
        compose.onNodeWithText("No matching apps").assertIsDisplayed()
        compose.onNodeWithText("Home").performClick()
        compose.onNodeWithText("Apps").performClick()
        compose.onNodeWithText("Search apps").performTextInput("com.android.settings")
        compose.onNodeWithText(settings.label).performClick()
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        assertTrue(device.wait(Until.hasObject(By.pkg("com.android.settings").depth(0)), 20_000))
    }

    @Test fun shipsDistinctExamplesAndRollsBackBadWatchedEdit() {
        app.configuration.install(Example.MIDNIGHT)
        compose.waitUntil(30_000) { app.configuration.state.value.active?.config?.theme?.font == Font.MONOSPACE }
        compose.onRoot().performTouchInput { swipeUp(startY = height * 0.68f, endY = height * 0.36f) }
        compose.onNodeWithText("Search apps").assertIsDisplayed()
        compose.onNodeWithText("Home").performClick()
        openRecovery()
        compose.onNodeWithText("Load Paper").performClick()
        compose.onNodeWithText("Replace").performClick()
        compose.waitUntil(30_000) { app.configuration.state.value.active?.config?.theme?.font == Font.SERIF }
        compose.onNodeWithText("Close recovery").performClick()
        compose.onNodeWithText("Cell", substring = true).assertIsDisplayed()

        val root = context.filesDir.toPath().resolve("config")
        val source = root.resolve("init.lua")
        val original = Files.readAllBytes(source).decodeToString()
        try {
            val pending = root.resolve(".test-write")
            Files.write(pending, original.replace("Cell {percentage}%", "Charge {percentage}%").encodeToByteArray())
            Files.move(pending, source, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            compose.waitUntil(30_000) {
                app.configuration.state.value.active?.config?.widgets?.any { it.format.startsWith("Charge") } == true
            }
            compose.onNodeWithText("Charge", substring = true).assertIsDisplayed()
            Files.write(source, "while true do end".encodeToByteArray())
            compose.waitUntil(30_000) { app.configuration.state.value.diagnostic?.message?.contains("execution limit") == true }
            compose.onNodeWithText("Charge", substring = true).assertIsDisplayed()
            openRecovery()
            compose.onNodeWithText("The previous configuration is active.").assertIsDisplayed()
        } finally {
            Files.write(source, original.encodeToByteArray())
            app.configuration.requestReload()
        }
    }

    @Test fun catalogReceivesInstallAndRemovalWhileHomeStaysVisible() {
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue(arguments.getString("packageFixture") == "enabled")
        val name = "dev.hyprlauncher.probe"
        fun shell(command: String): String {
            val descriptor = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
            return ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText() }
        }
        compose.onNodeWithText("Apps").performClick()
        compose.onNodeWithText("Search apps").performTextInput(name)
        compose.onNodeWithText("No matching apps").assertIsDisplayed()
        try {
            val installed = shell("pm install -r /data/local/tmp/hyprlauncher-probe.apk")
            assertTrue(installed, installed.contains("Success"))
            compose.waitUntil(30_000) { app.catalog.apps.value.any { it.packageName == name } }
            compose.onNodeWithText("Hyprlauncher Probe").assertIsDisplayed()
            val removed = shell("pm uninstall $name")
            assertTrue(removed, removed.contains("Success"))
            compose.waitUntil(30_000) { app.catalog.apps.value.none { it.packageName == name } }
            compose.onNodeWithText("No matching apps").assertIsDisplayed()
        } finally {
            shell("pm uninstall $name")
        }
    }

    private fun openRecovery() {
        compose.onNodeWithText("Recovery", substring = true).performClick()
        compose.onNodeWithText("Close recovery").assertIsDisplayed()
    }
}
