package dev.hyprlauncher

import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.hyprlauncher.config.Action

class MainActivity : ComponentActivity() {
    private val services get() = application as LauncherApplication
    private var drawer by mutableStateOf(false)
    private var recovery by mutableStateOf(false)
    private var homeRole by mutableStateOf(false)

    private val zipPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) services.configuration.import(uri)
    }
    private val zipDestination = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) services.configuration.export(uri)
    }
    private val rolePicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { refreshRole() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        drawer = savedInstanceState?.getBoolean("drawer") ?: false
        recovery = savedInstanceState?.getBoolean("recovery") ?: false
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent {
            val config by services.configuration.state.collectAsStateWithLifecycle()
            val apps by services.catalog.apps.collectAsStateWithLifecycle()
            val busy by services.configuration.busy.collectAsStateWithLifecycle()
            val message by services.configuration.message.collectAsStateWithLifecycle()
            val background = config.active?.config?.theme?.background ?: 0xff14171c
            val lightBars = !drawer && !recovery && Color(background).luminance() > 0.45f
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = lightBars
                    isAppearanceLightNavigationBars = lightBars
                }
            }
            BackHandler(drawer || recovery) { drawer = false; recovery = false }
            LauncherScreen(
                state = config,
                apps = apps,
                catalog = services.catalog,
                signals = services.signals,
                drawerOpen = drawer,
                recoveryOpen = recovery,
                onDrawer = { recovery = false; drawer = !drawer },
                onRecovery = { drawer = false; recovery = !recovery },
                onLaunch = ::launch,
                onMissing = { notify("App unavailable: $it") },
                onDispatch = { action ->
                    when (action) {
                        Action.ToggleDrawer -> drawer = !drawer
                        is Action.Launch -> apps.firstOrNull { it.packageName == action.packageName }
                            ?.let(::launch) ?: notify("App unavailable: ${action.packageName}")
                    }
                },
                recoveryActions = RecoveryActions(
                    busy = busy,
                    message = message,
                    homeRole = homeRole,
                    reload = services.configuration::requestReload,
                    selectExample = services.configuration::install,
                    restore = services.configuration::restoreLastGood,
                    importZip = { systemPicker { zipPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) } },
                    exportZip = { systemPicker { zipDestination.launch("hyprlauncher.zip") } },
                    selectHome = ::selectHome,
                ),
            )
        }
    }

    override fun onStart() {
        super.onStart()
        services.configuration.setVisible(true)
        services.catalog.setVisible(true)
        services.signals.setVisible(true)
    }

    override fun onResume() {
        super.onResume()
        refreshRole()
    }

    override fun onStop() {
        services.signals.setVisible(false)
        services.catalog.setVisible(false)
        services.configuration.setVisible(false)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.hasCategory(Intent.CATEGORY_HOME)) {
            drawer = false
            recovery = false
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("drawer", drawer)
        outState.putBoolean("recovery", recovery)
        super.onSaveInstanceState(outState)
    }

    private fun launch(app: AppEntry) {
        if (services.catalog.launch(app)) drawer = false else notify("App unavailable: ${app.label}")
    }

    private fun refreshRole() {
        val roles = getSystemService(RoleManager::class.java)
        homeRole = roles.isRoleAvailable(RoleManager.ROLE_HOME) && roles.isRoleHeld(RoleManager.ROLE_HOME)
    }

    private fun selectHome() {
        val roles = getSystemService(RoleManager::class.java)
        systemPicker {
            if (roles.isRoleAvailable(RoleManager.ROLE_HOME) && !roles.isRoleHeld(RoleManager.ROLE_HOME)) {
                rolePicker.launch(roles.createRequestRoleIntent(RoleManager.ROLE_HOME))
            } else {
                startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
            }
        }
    }

    private inline fun systemPicker(action: () -> Unit) {
        try { action() } catch (_: ActivityNotFoundException) { notify("This system action is unavailable") }
        catch (_: SecurityException) { notify("This system action was denied") }
    }

    private fun notify(message: String) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show() }
}
