package dev.hyprlauncher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.Collator

data class AppEntry(val component: ComponentName, val label: String, val info: LauncherActivityInfo, val revision: Long) {
    val packageName: String get() = component.packageName
}

class AppCatalog(private val context: Context) {
    private val launcher = context.getSystemService(LauncherApps::class.java)
    private val user = Process.myUserHandle()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refreshes = Channel<Unit>(Channel.CONFLATED)
    private val mutableApps = MutableStateFlow<List<AppEntry>>(emptyList())
    val apps = mutableApps.asStateFlow()
    private var observing = false
    @Volatile private var iconRevision = 0L
    private val icons = LruCache<IconKey, ImageBitmap>(96)

    private data class IconKey(val component: ComponentName, val source: String, val revision: Long, val density: Int)

    private val callback = object : LauncherApps.Callback() {
        override fun onPackageAdded(packageName: String, user: UserHandle) = onChange(user)
        override fun onPackageRemoved(packageName: String, user: UserHandle) = onChange(user)
        override fun onPackageChanged(packageName: String, user: UserHandle) = onChange(user)
        override fun onPackagesAvailable(packageNames: Array<String>, user: UserHandle, replacing: Boolean) = onChange(user)
        override fun onPackagesUnavailable(packageNames: Array<String>, user: UserHandle, replacing: Boolean) = onChange(user)
        override fun onPackagesSuspended(packageNames: Array<String>, user: UserHandle) = onChange(user)
        override fun onPackagesUnsuspended(packageNames: Array<String>, user: UserHandle) = onChange(user)
    }

    init {
        scope.launch {
            for (request in refreshes) mutableApps.value = discover()
        }
    }

    fun setVisible(visible: Boolean) {
        if (visible == observing) return
        observing = visible
        if (visible) {
            launcher.registerCallback(callback, Handler(Looper.getMainLooper()))
            refreshes.trySend(Unit)
        } else {
            launcher.unregisterCallback(callback)
        }
    }

    private fun onChange(profile: UserHandle) {
        if (profile != user) return
        iconRevision++
        refreshes.trySend(Unit)
    }

    @Suppress("DEPRECATION")
    private fun discover(): List<AppEntry> {
        val revision = iconRevision
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val launchable = context.packageManager.queryIntentActivities(launcherIntent, 0).mapTo(hashSetOf()) {
            ComponentName(it.activityInfo.packageName, it.activityInfo.name)
        }
        val collator = Collator.getInstance()
        return launcher.getActivityList(null, user)
            .filter { it.componentName.packageName != context.packageName && it.componentName in launchable }
            .map { AppEntry(it.componentName, it.label.toString(), it, revision) }
            .sortedWith(compareBy(collator) { entry: AppEntry -> entry.label }.thenBy { it.component.flattenToString() })
    }

    suspend fun icon(app: AppEntry, density: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        val key = IconKey(app.component, app.info.applicationInfo.publicSourceDir, app.revision, density)
        icons.get(key)?.let { return@withContext it }
        val icon = try {
            val drawable = app.info.getBadgedIcon(density).mutate()
            val size = (48L * density / 160).toInt().coerceIn(32, 128)
            val bitmap = createBitmap(size, size, Bitmap.Config.ARGB_8888)
            drawable.setBounds(0, 0, size, size)
            drawable.draw(Canvas(bitmap))
            bitmap.asImageBitmap()
        } catch (_: RuntimeException) {
            return@withContext null
        }
        icons.put(key, icon)
        icon
    }

    fun launch(app: AppEntry): Boolean = try {
        launcher.startMainActivity(app.component, user, null, null)
        true
    } catch (_: SecurityException) {
        onChange(user)
        false
    } catch (_: android.content.ActivityNotFoundException) {
        onChange(user)
        false
    }
}
