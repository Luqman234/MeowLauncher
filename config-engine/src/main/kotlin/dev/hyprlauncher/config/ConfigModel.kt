package dev.hyprlauncher.config

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Collections

data class SourceLocation(val file: String, val line: Int? = null)

data class Diagnostic(
    val message: String,
    val location: SourceLocation? = null,
    val suggestion: String? = null,
)

class ConfigException(val diagnostic: Diagnostic) : Exception(diagnostic.message)

enum class Anchor { TOP_LEFT, TOP_CENTER, TOP_RIGHT, CENTER_LEFT, CENTER, CENTER_RIGHT, BOTTOM_LEFT, BOTTOM_CENTER, BOTTOM_RIGHT }
enum class DockPosition { TOP, BOTTOM }
enum class Font { SANS, SERIF, MONOSPACE }
enum class WallpaperMode { COVER, CONTAIN }
enum class WidgetType { CLOCK, BATTERY }
enum class Gesture { SWIPE_UP, SWIPE_DOWN, SWIPE_LEFT, SWIPE_RIGHT, DOUBLE_TAP }

sealed interface Action {
    data object ToggleDrawer : Action
    data class Launch(val packageName: String) : Action
}

data class Theme(
    val background: Long = 0xff14171c,
    val foreground: Long = 0xffeef1f5,
    val accent: Long = 0xffaecbfa,
    val font: Font = Font.SANS,
    val rounding: Int = 16,
    val opacity: Float = 1f,
)

data class Wallpaper(val path: String, val mode: WallpaperMode)
data class Widget(
    val id: String,
    val type: WidgetType,
    val position: Anchor,
    val margin: Int,
    val format: String,
    val fontSize: Int,
)
data class Dock(val position: DockPosition, val rounding: Int, val apps: List<String>)

data class LauncherConfig(
    val theme: Theme = Theme(),
    val gapsIn: Int = 8,
    val gapsOut: Int = 16,
    val wallpaper: Wallpaper? = null,
    val widgets: List<Widget> = emptyList(),
    val dock: Dock? = null,
    val bindings: Map<Gesture, Action> = emptyMap(),
)

private fun fail(message: String, location: SourceLocation, suggestion: String? = null): Nothing =
    throw ConfigException(Diagnostic(message, location, suggestion))

internal data class Declaration(val name: String, val location: SourceLocation, val arguments: List<Any>)

internal object ConfigSchema {
    private val packageName = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
    private val color = Regex("#(?:[0-9a-fA-F]{6}|[0-9a-fA-F]{8})")
    private val identifier = Regex("[A-Za-z][A-Za-z0-9_-]{0,47}")

    fun validate(declarations: List<Declaration>, bundle: ConfigBundle): LauncherConfig {
        var base: LauncherConfig? = null
        var dock: Dock? = null
        val widgets = linkedMapOf<String, Widget>()
        val bindings = linkedMapOf<Gesture, Action>()
        for ((name, location, arguments) in declarations) {
            when (name) {
                "setup" -> {
                    if (base != null) fail("launcher.setup can only be called once", location)
                    base = setup(Fields(arguments.single(), "setup", location), bundle)
                }
                "widget.create" -> {
                    val widget = widget(Fields(arguments.single(), "widget", location))
                    if (widgets.putIfAbsent(widget.id, widget) != null)
                        fail("Duplicate widget id '${widget.id}'", location)
                    if (widgets.size > 12) fail("At most 12 widgets may be configured", location)
                }
                "dock.create" -> {
                    if (dock != null) fail("Only one dock may be configured", location)
                    val fields = Fields(arguments.single(), "dock", location)
                    val apps = fields.array("apps")
                    if (apps.size > 8) fields.invalid("apps", "at most eight app package names")
                    val packages = apps.map { app ->
                        if (app !is String || !isPackage(app)) fields.invalid("apps", "Android package names")
                        app
                    }
                    if (packages.distinct().size != packages.size) fields.invalid("apps", "unique package names")
                    dock = Dock(
                        fields.enum("position", DockPosition.entries, DockPosition.BOTTOM),
                        fields.int("rounding", 16, 0..48),
                        Collections.unmodifiableList(packages),
                    )
                    fields.finish()
                }
                "bind" -> {
                    val gesture = enumValue(arguments[0], Gesture.entries)
                        ?: fail("Unknown gesture '${describe(arguments[0])}'", location,
                            Gesture.entries.joinToString { it.name.lowercase() })
                    val raw = arguments[1]
                    val action = when {
                        raw == "drawer.toggle" -> Action.ToggleDrawer
                        raw is String && raw.startsWith("app.launch:") && isPackage(raw.substringAfter(':')) ->
                            Action.Launch(raw.substringAfter(':'))
                        else -> fail("Unknown dispatcher '${describe(raw)}'", location,
                            "Use drawer.toggle or app.launch:<package>")
                    }
                    if (bindings.putIfAbsent(gesture, action) != null)
                        fail("Duplicate binding for '${gesture.name.lowercase()}'", location)
                }
                else -> fail("Unknown launcher API call", location)
            }
        }
        return (base ?: fail("Missing launcher.setup with api_version = 1", SourceLocation("init.lua")))
            .copy(
                widgets = Collections.unmodifiableList(widgets.values.toList()),
                dock = dock,
                bindings = Collections.unmodifiableMap(bindings),
            )
    }

    private fun setup(fields: Fields, bundle: ConfigBundle): LauncherConfig {
        val version = fields.int("api_version", null, 1..Int.MAX_VALUE)
        if (version != 1) fail("Unsupported configuration API version $version", fields.location, "Use api_version = 1")
        val general = fields.section("general")
        val gapsIn = general.int("gaps_in", 8, 0..32)
        val gapsOut = general.int("gaps_out", 16, 0..48)
        general.finish()
        val decoration = fields.section("decoration")
        val defaults = Theme()
        val theme = Theme(
            background = decoration.color("background", defaults.background),
            foreground = decoration.color("foreground", defaults.foreground),
            accent = decoration.color("accent", defaults.accent),
            font = decoration.enum("font", Font.entries, defaults.font),
            rounding = decoration.int("rounding", defaults.rounding, 0..48),
            opacity = decoration.number("opacity", 1.0, 0.2..1.0).toFloat(),
        )
        decoration.finish()
        val wallpaper = fields.optionalSection("wallpaper")?.let {
            val path = it.string("path")
            if (!ConfigBundle.isWallpaper(path) || !bundle.contains(path))
                it.invalid("path", "an existing PNG, JPEG, or WebP under assets/wallpapers")
            val mode = it.enum("mode", WallpaperMode.entries, WallpaperMode.COVER)
            it.finish()
            Wallpaper(path, mode)
        }
        fields.finish()
        return LauncherConfig(theme, gapsIn, gapsOut, wallpaper)
    }

    private fun widget(fields: Fields): Widget {
        val id = fields.string("id")
        if (!identifier.matches(id)) fields.invalid("id", "an identifier of up to 48 ASCII characters")
        val type = fields.enum("type", WidgetType.entries)
        val format = fields.string("format", if (type == WidgetType.CLOCK) "HH:mm" else "{percentage}%")
        if (format.length > 64 || format.any { it.isISOControl() }) fields.invalid("format", "1–64 display characters")
        when (type) {
            WidgetType.CLOCK -> {
                val patternTokens = format.replace(Regex("'(?:[^']|'')*'"), "")
                if (patternTokens.any { it in "sSnNA" })
                    fields.invalid("format", "a clock pattern with minute precision")
                try {
                    DateTimeFormatter.ofPattern(format).format(ZonedDateTime.now())
                } catch (_: IllegalArgumentException) {
                    fields.invalid("format", "a valid DateTimeFormatter pattern, such as HH:mm")
                }
            }
            WidgetType.BATTERY -> {
                val remainder = format.replace("{percentage}", "")
                if (format == remainder || remainder.any { it == '{' || it == '}' })
                    fields.invalid("format", "text containing {percentage}")
            }
        }
        val widget = Widget(
            id, type, fields.enum("position", Anchor.entries, Anchor.TOP_LEFT),
            fields.int("margin", 0, 0..48), format,
            fields.int("font_size", if (type == WidgetType.CLOCK) 48 else 16, 10..96),
        )
        fields.finish()
        return widget
    }

    private fun isPackage(value: String): Boolean = value.length <= 180 && packageName.matches(value)

    private fun describe(value: Any): String = (value as? String)?.take(80) ?: "non-string value"

    private fun <T : Enum<T>> enumValue(value: Any, options: List<T>): T? =
        options.find { it.name.lowercase() == value }

    private class Fields(value: Any, val path: String, val location: SourceLocation) {
        private val values: Map<*, *> = value as? Map<*, *> ?: fail("$path must be a table of named fields", location)
        private val used = mutableSetOf<String>()

        private fun take(key: String): Any? {
            used += key
            return values[key]
        }

        fun invalid(key: String, expected: String): Nothing = fail("$path.$key must be $expected", location)

        fun optionalSection(key: String): Fields? = take(key)?.let { Fields(it, "$path.$key", location) }

        fun section(key: String): Fields = optionalSection(key) ?: Fields(emptyMap<String, Any>(), "$path.$key", location)

        fun string(key: String, default: String? = null): String {
            val value = take(key) ?: return default ?: invalid(key, "a nonempty string")
            return (value as? String)?.takeUnless { it.isEmpty() } ?: invalid(key, "a nonempty string")
        }

        fun array(key: String): List<*> = when (val value = take(key)) {
            is List<*> -> value
            is Map<*, *> -> if (value.isEmpty()) emptyList<Any>() else invalid(key, "an array")
            else -> invalid(key, "an array")
        }

        fun int(key: String, default: Int?, range: IntRange): Int {
            val value = take(key) ?: return default ?: invalid(key, "an integer in $range")
            val number = value as? Double ?: invalid(key, "an integer in $range")
            if (number % 1.0 != 0.0 || number < range.first || number > range.last)
                invalid(key, "an integer in $range")
            return number.toInt()
        }

        fun number(key: String, default: Double, range: ClosedFloatingPointRange<Double>): Double {
            val value = take(key) ?: return default
            return (value as? Double)?.takeIf { it in range } ?: invalid(key, "a number in $range")
        }

        fun <T : Enum<T>> enum(key: String, options: List<T>, default: T? = null): T {
            val value = take(key)
            return value?.let { enumValue(it, options) } ?: if (value == null && default != null) default else
                invalid(key, "one of ${options.joinToString { it.name.lowercase() }}")
        }

        fun color(key: String, default: Long): Long {
            val value = take(key) ?: return default
            if (value !is String || !color.matches(value)) invalid(key, "#RRGGBB or #AARRGGBB")
            return value.drop(1).toLong(16) or if (value.length == 7) 0xff000000 else 0
        }

        fun finish() {
            val unknown = values.keys.filterNot { it in used }.map { it.toString() }.sorted()
            if (unknown.isNotEmpty()) fail("Unknown field $path.${unknown.first().take(80)}", location)
        }
    }
}
