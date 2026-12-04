# Configuration

The private working directory is `files/config/` inside Hyprlauncher's Android app data. The required entry point is `init.lua`. Lua modules and raster wallpapers can be grouped into portable directories.

```text
init.lua
modules/gestures.lua
themes/palette.lua
widgets/clock.lua
assets/wallpapers/home.png
```

Use UTF-8 Lua source. Import a module with `require("themes.palette")`. Module names use ASCII letters, digits, underscores and dots, with letters or underscore at the start. A module is evaluated at most once per load, and its first return value is cached. Circular imports and attempts to import `init.lua` are rejected.

## Storage Access Framework

**Import configuration ZIP** opens the Android document picker. The app reads the chosen stream, validates its paths and content, and copies accepted files into app-private storage. SAF providers expose document URIs, which may represent cloud storage, removable media, or a virtual provider. Hyprlauncher makes a local copy and accesses the provider only during the explicit operation. The user can choose a local document location for offline use.

**Export working files** writes a ZIP through Android's document creation picker. Export captures the working draft, which may contain invalid Lua. The last known good bundle stays private. Keep `init.lua` at the archive root and ZIP the contents of the tree. ZIP entries support `.lua` sources and lowercase `.png`, `.jpg`, `.jpeg`, or `.webp` files under `assets/wallpapers/`.

```bash
mkdir -p /tmp/hypr-config
unzip -q "$HOME/Downloads/hyprlauncher.zip" -d /tmp/hypr-config
cd /tmp/hypr-config
${EDITOR:-vi} init.lua
zip -r "$HOME/Downloads/hyprlauncher-edited.zip" init.lua modules assets
```

Pass only directories that exist. To package Paper, use `init.lua themes assets`. To package Midnight, use `init.lua modules`.

## Debug-build live editing

Launch the app once to seed the private directory. With an emulator connected, write a complete file and rename it into place so the watcher sees a complete edit.

```bash
adb -s emulator-5554 shell -T 'run-as dev.hyprlauncher sh -c "cat > files/config/.init.tmp && mv files/config/.init.tmp files/config/init.lua"' < init.lua
```

Use a development copy of the entire tree for configurations with modules and assets. File watching runs while the launcher is visible, debounces bursts, and checks the tree again when the launcher becomes visible. Use **Reload configuration** after edits if the underlying filesystem missed a change event. When a draft fails, **Recovery** reports the error, often with the file and line. **Restore last working files** copies the accepted tree back to the working directory. The examples include all files required by the documented v1 API.
