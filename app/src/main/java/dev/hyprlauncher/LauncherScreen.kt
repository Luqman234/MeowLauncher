package dev.hyprlauncher

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.hyprlauncher.config.Action
import dev.hyprlauncher.config.Anchor
import dev.hyprlauncher.config.ConfigState
import dev.hyprlauncher.config.Dock
import dev.hyprlauncher.config.DockPosition
import dev.hyprlauncher.config.Font
import dev.hyprlauncher.config.Gesture
import dev.hyprlauncher.config.LauncherConfig
import dev.hyprlauncher.config.Theme
import dev.hyprlauncher.config.WallpaperMode
import dev.hyprlauncher.config.Widget
import dev.hyprlauncher.config.WidgetType
import java.time.format.DateTimeFormatter
import kotlin.math.abs

data class RecoveryActions(
    val busy: Boolean,
    val message: String?,
    val homeRole: Boolean,
    val reload: () -> Unit,
    val selectExample: (Example) -> Unit,
    val restore: () -> Unit,
    val importZip: () -> Unit,
    val exportZip: () -> Unit,
    val selectHome: () -> Unit,
)

private val controlBackground = Color(0xff181b20)
private val controlForeground = Color(0xfff1f4f8)
private val controlAccent = Color(0xffc5dcff)
private val controlColors = darkColorScheme(
    surface = controlBackground, onSurface = controlForeground, primary = controlAccent, onPrimary = controlBackground,
)

@Composable
fun LauncherScreen(
    state: ConfigState<Bitmap?>,
    apps: List<AppEntry>,
    catalog: AppCatalog,
    signals: DeviceSignals,
    drawerOpen: Boolean,
    recoveryOpen: Boolean,
    onDrawer: () -> Unit,
    onRecovery: () -> Unit,
    onLaunch: (AppEntry) -> Unit,
    onMissing: (String) -> Unit,
    onDispatch: (Action) -> Unit,
    recoveryActions: RecoveryActions,
) {
    MaterialTheme(colorScheme = controlColors, typography = Typography()) {
        val config = state.active?.config ?: LauncherConfig()
        val wallpaper = state.active?.prepared
        val background = if (drawerOpen || recoveryOpen) controlBackground else Color(config.theme.background)
        CompositionLocalProvider(LocalContentColor provides controlForeground) {
            Box(Modifier.fillMaxSize().background(Color.Black).background(background)) {
                if (!drawerOpen && !recoveryOpen && wallpaper != null) {
                    val image = remember(wallpaper) { wallpaper.asImageBitmap() }
                    Image(
                        bitmap = image,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = if (config.wallpaper?.mode == WallpaperMode.CONTAIN) ContentScale.Fit else ContentScale.Crop,
                    )
                }
                Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding()) {
                    Surface(color = controlBackground, contentColor = controlForeground) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(onClick = onDrawer) { Text(if (drawerOpen) "Home" else "Apps") }
                            TextButton(onClick = onRecovery) {
                                Text(when {
                                    recoveryOpen -> "Close recovery"
                                    state.diagnostic != null -> "Recovery • Error"
                                    else -> "Recovery"
                                })
                            }
                        }
                    }
                    when {
                        recoveryOpen -> RecoveryScreen(state, recoveryActions)
                        drawerOpen -> Drawer(apps, catalog, onLaunch, config)
                        else -> Home(config, apps, catalog, signals, onLaunch, onMissing, onDispatch)
                    }
                }
            }
        }
    }
}

@Composable
private fun Home(
    config: LauncherConfig,
    apps: List<AppEntry>,
    catalog: AppCatalog,
    signals: DeviceSignals,
    launch: (AppEntry) -> Unit,
    missing: (String) -> Unit,
    dispatch: (Action) -> Unit,
) {
    val dock = config.dock
    Column(
        Modifier.fillMaxSize().padding(horizontal = config.gapsOut.dp, vertical = config.gapsOut.dp),
        verticalArrangement = Arrangement.spacedBy(config.gapsIn.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (dock?.position == DockPosition.TOP) AppDock(dock, config, apps, catalog, launch, missing)
        val handler = rememberUpdatedState(dispatch)
        val groups = remember(config.widgets) { config.widgets.groupBy { it.position } }
        Column(Modifier.weight(1f).fillMaxWidth().homeGestures(config.bindings, handler)) {
            Anchor.entries.chunked(3).forEachIndexed { row, anchors ->
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(config.gapsIn.dp)) {
                    anchors.forEachIndexed { column, anchor ->
                        val horizontal = when (column) {
                            0 -> Alignment.Start
                            1 -> Alignment.CenterHorizontally
                            else -> Alignment.End
                        }
                        val vertical = when (row) {
                            0 -> Alignment.Top
                            1 -> Alignment.CenterVertically
                            else -> Alignment.Bottom
                        }
                        Box(Modifier.weight(1f).fillMaxSize().clipToBounds(), contentAlignment = androidx.compose.ui.BiasAlignment(
                            horizontalBias = (column - 1).toFloat(), verticalBias = (row - 1).toFloat(),
                        )) {
                            val widgets = groups[anchor].orEmpty()
                            if (widgets.isNotEmpty()) {
                                Column(
                                    modifier = if (widgets.size > 1) Modifier.verticalScroll(rememberScrollState()) else Modifier,
                                    horizontalAlignment = horizontal,
                                    verticalArrangement = Arrangement.spacedBy(config.gapsIn.dp, vertical),
                                ) {
                                    widgets.forEach { widget -> HomeWidget(widget, config, signals, column) }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (dock?.position == DockPosition.BOTTOM) AppDock(dock, config, apps, catalog, launch, missing)
    }
}

@Composable
private fun HomeWidget(widget: Widget, config: LauncherConfig, signals: DeviceSignals, column: Int) {
    val text = when (widget.type) {
        WidgetType.CLOCK -> {
            val now by signals.time.collectAsStateWithLifecycle()
            val formatter = remember(widget.format, LocalConfiguration.current) { DateTimeFormatter.ofPattern(widget.format) }
            formatter.format(now)
        }
        WidgetType.BATTERY -> {
            val battery by signals.battery.collectAsStateWithLifecycle()
            widget.format.replace("{percentage}", battery?.toString() ?: "—")
        }
    }
    BoxWithConstraints {
        val margin = widget.margin.dp.coerceAtMost(maxWidth / 4).coerceAtMost(maxHeight / 4)
        BasicText(
            text = text,
            modifier = Modifier.clip(RoundedCornerShape(config.theme.rounding.dp))
                .background(surfaceColor(config.theme))
                .padding(margin),
            style = TextStyle(
                color = Color(config.theme.foreground),
                fontFamily = fontFamily(config.theme.font),
                textAlign = when (column) { 0 -> TextAlign.Start; 1 -> TextAlign.Center; else -> TextAlign.End },
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            autoSize = TextAutoSize.StepBased(10.sp, widget.fontSize.sp, 1.sp),
        )
    }
}

private fun Modifier.homeGestures(bindings: Map<Gesture, Action>, dispatch: State<(Action) -> Unit>): Modifier {
    if (bindings.isEmpty()) return this
    return pointerInput(bindings) {
        val swipeThreshold = 56.dp.toPx()
        val tapSlop = viewConfiguration.touchSlop
        var lastTapTime: Long? = null
        var lastTapPosition = Offset.Zero
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = true, pass = PointerEventPass.Final)
            var ownedByChild = false
            var end = down
            var movement = 0f
            do {
                val event = awaitPointerEvent(PointerEventPass.Final)
                end = event.changes.firstOrNull { it.id == down.id } ?: break
                movement = maxOf(movement, (end.position - down.position).getDistance())
                if (event.changes.size != 1 || end.isConsumed) ownedByChild = true
            } while (end.pressed)
            val delta = end.position - down.position
            val gesture = when {
                ownedByChild || end.pressed -> null
                abs(delta.x) >= swipeThreshold && abs(delta.x) > abs(delta.y) ->
                    if (delta.x > 0) Gesture.SWIPE_RIGHT else Gesture.SWIPE_LEFT
                abs(delta.y) >= swipeThreshold ->
                    if (delta.y > 0) Gesture.SWIPE_DOWN else Gesture.SWIPE_UP
                movement <= tapSlop && end.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis -> {
                    val prior = lastTapTime
                    val since = if (prior == null) Long.MAX_VALUE else down.uptimeMillis - prior
                    if (since in viewConfiguration.doubleTapMinTimeMillis..viewConfiguration.doubleTapTimeoutMillis &&
                        (lastTapPosition - end.position).getDistance() < tapSlop * 2
                    ) Gesture.DOUBLE_TAP else null
                }
                else -> null
            }
            if (gesture == null && !ownedByChild && !end.pressed && movement <= tapSlop &&
                end.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis
            ) {
                lastTapTime = end.uptimeMillis
                lastTapPosition = end.position
            } else {
                lastTapTime = null
            }
            bindings[gesture]?.let(dispatch.value)
        }
    }
}

@Composable
private fun AppDock(
    dock: Dock,
    config: LauncherConfig,
    apps: List<AppEntry>,
    catalog: AppCatalog,
    launch: (AppEntry) -> Unit,
    missing: (String) -> Unit,
) {
    if (dock.apps.isEmpty()) return
    val byPackage = remember(apps) { apps.groupBy { it.packageName } }
    Surface(
        color = surfaceColor(config.theme),
        shape = RoundedCornerShape(dock.rounding.dp),
        border = BorderStroke(1.dp, Color(config.theme.accent).let { it.copy(alpha = it.alpha * 0.45f) }),
    ) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(config.gapsIn.dp),
        ) {
            dock.apps.forEach { name ->
                val app = byPackage[name]?.firstOrNull()
                Column(
                    Modifier.size(width = 68.dp, height = 64.dp).clickable { if (app == null) missing(name) else launch(app) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (app != null) AppIcon(app, catalog) else Text("—", color = Color(config.theme.accent), fontSize = 24.sp)
                    Text(
                        app?.label ?: name.substringAfterLast('.'),
                        color = Color(config.theme.foreground), fontFamily = fontFamily(config.theme.font),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun Drawer(apps: List<AppEntry>, catalog: AppCatalog, launch: (AppEntry) -> Unit, config: LauncherConfig) {
    var query by rememberSaveable { mutableStateOf("") }
    val filtered = remember(apps, query) {
        val search = query.trim()
        apps.filter { search.isEmpty() || it.label.contains(search, ignoreCase = true) || it.packageName.contains(search, ignoreCase = true) }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it.take(120) },
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            label = { Text("Search apps") },
            singleLine = true,
        )
        if (filtered.isEmpty()) {
            Text(if (query.isBlank()) "No launchable apps found" else "No matching apps", Modifier.padding(12.dp))
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(filtered, key = { it.component.flattenToString() }) { app ->
                Row(
                    Modifier.fillMaxWidth().clickable { launch(app) }.padding(vertical = 8.dp, horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppIcon(app, catalog)
                    Text(app.label, fontFamily = fontFamily(config.theme.font))
                }
            }
        }
    }
}

@Composable
private fun AppIcon(app: AppEntry, catalog: AppCatalog) {
    val density = LocalConfiguration.current.densityDpi
    val icon by produceState<ImageBitmap?>(null, app, density) {
        value = null
        value = catalog.icon(app, density)
    }
    val bitmap = icon
    if (bitmap != null) Image(bitmap, contentDescription = null, modifier = Modifier.size(36.dp))
    else Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) { Text(app.label.take(1).uppercase()) }
}

@Composable
private fun RecoveryScreen(state: ConfigState<Bitmap?>, actions: RecoveryActions) {
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val diagnostic = state.diagnostic
        if (diagnostic != null) {
            Text("Configuration error", style = MaterialTheme.typography.titleLarge)
            diagnostic.location?.let { location ->
                Text(location.file + (location.line?.let { " · line $it" } ?: ""))
            }
            Text(diagnostic.message)
            diagnostic.suggestion?.let { Text(it) }
            Text(if (state.active != null) "The previous configuration is active." else "Built-in recovery is active.")
        } else if (state.active == null) {
            Text("Built-in recovery is active.")
        }
        if (actions.busy) Text("Working…")
        actions.message?.let { Text(it) }
        RecoveryButton("Reload configuration", !actions.busy, actions.reload)
        RecoveryButton("Import configuration ZIP", !actions.busy, actions.importZip)
        RecoveryButton("Export working files", !actions.busy, actions.exportZip)
        RecoveryButton("Restore last working files", !actions.busy && state.active != null) { pending = "restore" }
        Example.entries.forEach { example ->
            RecoveryButton("Load ${example.title}", !actions.busy) { pending = example.name }
        }
        RecoveryButton(if (actions.homeRole) "Manage default Home app" else "Set as default Home app", true, actions.selectHome)
    }
    pending?.let { choice ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Replace working configuration?") },
            text = { Text("This replaces the private configuration files.") },
            confirmButton = {
                TextButton(onClick = {
                    pending = null
                    if (choice == "restore") actions.restore() else actions.selectExample(Example.valueOf(choice))
                }) { Text("Replace") }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun RecoveryButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    Button(onClick, enabled = enabled, colors = ButtonDefaults.buttonColors(containerColor = controlAccent)) { Text(label) }
}

private fun fontFamily(font: Font): FontFamily = when (font) {
    Font.SANS -> FontFamily.SansSerif
    Font.SERIF -> FontFamily.Serif
    Font.MONOSPACE -> FontFamily.Monospace
}

private fun surfaceColor(theme: Theme): Color {
    val background = Color(theme.background)
    return background.copy(alpha = background.alpha * theme.opacity)
}
