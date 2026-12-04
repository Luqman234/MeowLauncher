local launcher = require("launcher")
local palette = require("themes.paper")

launcher.setup({
    api_version = launcher.api_version,
    general = { gaps_in = 4, gaps_out = 10 },
    decoration = {
        background = palette.background, foreground = palette.foreground,
        accent = palette.accent, font = "serif", rounding = 4, opacity = 0.86
    },
    wallpaper = { path = "assets/wallpapers/paper.png", mode = "cover" }
})

launcher.widget.create({
    id = "time", type = "clock", position = "center", margin = 6,
    format = "HH:mm", font_size = 70
})
launcher.widget.create({
    id = "cell", type = "battery", position = "bottom_center",
    format = "Cell {percentage}%", font_size = 20
})
launcher.dock.create({
    position = "top", rounding = 4,
    apps = { "com.android.settings", "com.android.calculator2" }
})
launcher.bind("swipe_down", "drawer.toggle")
launcher.bind("swipe_left", "app.launch:com.android.settings")
