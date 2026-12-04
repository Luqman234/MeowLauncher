local launcher = require("launcher")
local palette = require("modules.palette")

launcher.setup({
    api_version = 1,
    general = { gaps_in = 8, gaps_out = 14 },
    decoration = {
        background = palette.background, foreground = palette.foreground,
        accent = palette.accent, font = "monospace", rounding = 14, opacity = 0.94
    }
})

launcher.widget.create({
    id = "clock", type = "clock", position = "top_left", margin = 6,
    format = "HH:mm", font_size = 56
})
launcher.widget.create({
    id = "battery", type = "battery", position = "bottom_right", margin = 4,
    format = "{percentage}%", font_size = 18
})
launcher.dock.create({
    position = "bottom", rounding = 22,
    apps = { "com.android.settings", "com.android.camera2", "com.android.chrome" }
})
launcher.bind("swipe_up", "drawer.toggle")
launcher.bind("double_tap", "drawer.toggle")
