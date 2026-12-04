# Launcher Lua API v1

```lua
local launcher = require("launcher")

launcher.setup({
    api_version = 1,
    general = { gaps_in = 8, gaps_out = 16 },
    decoration = {
        background = "#1E1E2E",
        foreground = "#CDD6F4",
        accent = "#89B4FA",
        font = "monospace",
        rounding = 14,
        opacity = 0.95,
    },
})

launcher.widget.create({
    id = "main_clock", type = "clock", position = "top_left", margin = 6,
    format = "HH:mm", font_size = 48,
})
launcher.widget.create({
    id = "battery", type = "battery", position = "bottom_right",
    format = "Battery {percentage}%", font_size = 16,
})
launcher.dock.create({
    position = "bottom", rounding = 24, apps = { "com.android.settings", "org.mozilla.firefox" },
})
launcher.bind("swipe_up", "drawer.toggle")
launcher.bind("double_tap", "app.launch:com.android.settings")
```

## Configuration calls

| API | Contract |
| --- | --- |
| `launcher.api_version` | Read-only integer set to 1. |
| `launcher.setup(table)` | Exactly one call is required. Set `api_version = 1`. All other sections and fields are optional. |
| `launcher.widget.create(table)` | Requires a unique `id` and a supported `type`. At most 12 widgets. |
| `launcher.dock.create(table)` | Optional, one dock. Requires an `apps` array of up to eight distinct package names. |
| `launcher.bind(gesture, dispatcher)` | Optional, one declaration per gesture. Uses a dispatcher string. |

### Setup fields

| Field | Accepted values and default |
| --- | --- |
| `general.gaps_in` | Integer dp, 0–32, default 8. |
| `general.gaps_out` | Integer dp, 0–48, default 16. |
| `decoration.background` | `#RRGGBB` or `#AARRGGBB`, default `#14171C`. |
| `decoration.foreground` | Same syntax, default `#EEF1F5`. |
| `decoration.accent` | Same syntax, default `#AECBFA`. Tints the dock border and unavailable app marker. |
| `decoration.font` | `sans`, `serif`, or `monospace`, default `sans`. |
| `decoration.rounding` | Widget surface radius in dp, 0–48, default 16. |
| `decoration.opacity` | Widget and dock surface opacity, 0.2–1.0, default 1. |
| `wallpaper.path` | Required inside `wallpaper`. A raster file under `assets/wallpapers/`. |
| `wallpaper.mode` | `cover` crops to fill, `contain` fits inside. Default `cover`. |

### Widget and dock fields

Widget `id` starts with an ASCII letter, followed by letters, digits, underscores, or hyphens, up to 48 characters. `position` accepts `top_left`, `top_center`, `top_right`, `center_left`, `center`, `center_right`, `bottom_left`, `bottom_center`, or `bottom_right`. The default is `top_left`. `margin` accepts 0–48 dp. `font_size` accepts 10–96 sp and sets a maximum. Text size adapts to available space.

- `type = "clock"` uses Java DateTimeFormatter patterns with minute precision. Default `format` is `HH:mm` and default font size is 48 sp. `hh:mm a` is another valid format. Clock values update on Android time broadcasts. [Pattern reference](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/time/format/DateTimeFormatter.html)
- `type = "battery"` substitutes `{percentage}` in the format. Default `format` is `{percentage}%` and default font size is 16 sp.

A dock's `position` is `top` or `bottom` (default). `rounding` is 0–48 dp (default 16). A dock with an empty `apps` array is hidden. App names resolve to the first matching activity by current catalog order. A missing package remains visible with an unavailable marker.

### Gestures and dispatchers

Gestures are `swipe_up`, `swipe_down`, `swipe_left`, `swipe_right`, and `double_tap`. Supported dispatchers are `drawer.toggle` and `app.launch:<package>`. They run in Kotlin upon a recognized gesture on the home layout. The app validates package syntax during loading and resolves the installed activity at dispatch time.

Version 1 rejects unknown fields, API members, gestures, dispatchers, incompatible versions, duplicates, and unsupported value types. Lua functions can compute configuration and organize modules. Event callbacks, programmatic dispatch during evaluation, custom fonts, workspaces, animations, Android widgets, and system capabilities are future work.
