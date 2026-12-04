# Hyprlauncher

Hyprlauncher 0.1.0 is a native Android 10+ HOME launcher configured with Lua. The same APK renders different home layouts, palettes, fonts, wallpapers, widgets, docks, and gestures from portable files. It runs offline on stock Android and uses the Android Home role.

Stage 1 includes a searchable app drawer, personal-profile app discovery, clock and battery widgets, a configurable dock, declarative gestures, automatic and manual reload, and a recovery panel. **Midnight** uses a dark monospace layout and bottom dock. **Paper** uses a light serif layout, a raster wallpaper, a centered clock, and a top dock.

## Build and install

Install JDK 17, the Android command-line tools, Android platform 36, Build Tools 36.0.0, NDK 28.2.13676358, and SDK CMake 3.22.1. The project uses the Gradle 8.13 wrapper and Kotlin 2.2.21. Host tests also require a C compiler and host CMake 3.22+. Follow the [Arch Linux setup](docs/DEVELOPMENT.md) for the exact SDK commands.

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk
export ANDROID_HOME="$HOME/Android/Sdk"
export PATH="$ANDROID_HOME/platform-tools:$PATH"

./gradlew :config-engine:test :app:lintDebug :app:assembleDebug
adb devices -l
adb -s emulator-5554 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5554 shell am start -n dev.hyprlauncher/.MainActivity
```

Use your emulator's serial in the ADB commands. Open **Recovery → Set as default Home app** and confirm Android's chooser. You can change Home apps from the system's default app settings.

## Configure and recover

1. Open **Recovery** and load **Midnight** or **Paper**.
2. Select **Export working files**. Extract the ZIP, edit `init.lua` and its modules, then ZIP the contents with `init.lua` at the archive root.
3. Select **Import configuration ZIP**. The launcher validates the bundle before installing it and keeps its previous snapshot if validation fails.
4. Edit the private working files on a debug build via ADB for live iteration. The launcher watches them while visible and checks again on resume. **Reload configuration** triggers an immediate check.
5. Use **Restore last working files** or load a built-in example to recover the working directory.

The examples are in [the APK's example assets](app/src/main/assets/examples). See [configuration workflow](docs/CONFIGURATION.md), [Lua API v1](docs/LUA_API.md), [sandbox limits](docs/SECURITY.md), and the [Stage 0–1 engineering report](docs/engineering/STAGE_0_1.md).

Home gestures affect the launcher surface. Android owns system navigation, Recents, the notification shade, and the lock screen. Stage 1 lists personal-profile apps, renders two built-in widget types, and supports anchored placements. The [roadmap](docs/ROADMAP.md) covers the broader layout, animation, widget, and tooling plans.
