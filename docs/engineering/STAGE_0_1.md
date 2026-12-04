# Stage 0 and Stage 1 engineering report

## Scope and decisions

Hyprlauncher 0.1.0 uses Kotlin, Compose, Coroutines, StateFlow, LauncherApps, SAF, and Lua 5.4.9 through C/JNI. The Android baseline is API 29, which includes the official Home role. Stage 1 uses a nine-anchor home layout and declarative gesture actions. It ships Midnight and Paper in the same APK. A fixed recovery panel provides manual reload, example selection, import/export, working-file restoration, and access to the Android Home role.

The project began in an empty Git repository on Arch Linux. Java and javac 27.0.1.1, host CMake 4.5.1, GCC, Clang, Ninja, ADB 37.0.0p1, and a host Lua 5.4.9 library were present. Gradle, the SDK, NDK, Android emulator, and standalone Kotlin tooling were absent from the initial environment. A temporary Temurin 17 JDK, Android SDK 36, NDK r28c, and SDK CMake 3.22.1 were provisioned. Gradle 8.13 and Kotlin 2.2.21 came from the pinned wrapper and plugin. The project uses vendored PUC Lua source verified against the published archive SHA-256.

The ignored `.local-android/tools/` directory retains the session's JDK, SDK, and Gradle cache. From the workspace root, set `JAVA_HOME="$PWD/.local-android/tools/jdk"`, `ANDROID_HOME="$PWD/.local-android/tools/android-sdk"`, and `GRADLE_USER_HOME="$PWD/.local-android/tools/gradle"` to reuse them.

The [runtime ADR](../adr/0001-lua-runtime.md) compares PUC Lua, Cobalt, LuaJ, and LuaJava. The [sandbox threat model](../SECURITY.md) records the in-process native trust boundary, resource limits, and residual hazards.

## Verified on the development host

| Check | Result |
| --- | --- |
| JVM and native regression tests | 23 passed, 0 failed, 0 skipped. The tests run Lua through the production C/JNI boundary and cover configuration validation, modules, limits, sandbox restrictions, portable bundles, failed archive writes, transaction rollback, concurrent and repeated reloads, and restart recovery without Lua re-evaluation. |
| Debug build and instrumentation build | `:app:assembleDebug` and `:app:assembleDebugAndroidTest` passed. |
| Android lint | Passed with zero errors and eight advisory warnings covering dependency updates and legacy backup rules. Android 10–11 use `allowBackup="false"`. |
| APK inspection | APK Signature Scheme v2 verified. ZIP 16 KiB alignment verified. Manifest contains MAIN/HOME/DEFAULT and MAIN/LAUNCHER. Version is 0.1.0, minimum SDK 29, target SDK 36. Both examples and the trusted Lua bootstrap are packaged. |
| ABI inspection | `liblauncher_lua.so` present for arm64-v8a, armeabi-v7a, x86_64, and x86. Both 64-bit ELF files have 16 KiB LOAD alignment. |

## Android acceptance status

The stock Android 16/API 36 x86_64 emulator ran all four instrumentation tests with zero failures or skips. They verified HOME intent resolution, app discovery and launch, missing package handling, search, live install and removal callbacks, device rotation and activity recreation, access to recovery, both example configurations, a swipe binding, a watched edit without rebuilding, and retention of the accepted UI after a looping Lua draft.

The sandbox initially hid the host's KVM device. Software emulation booted and installed the APK but hit Android process-attach and System UI timeouts. The host KVM acceleration check succeeded, and the hardware-accelerated rerun passed. See [the Android test instructions](../DEVELOPMENT.md) for the reproducible emulator test command.

Manual checks on the same Android release confirmed three additional paths.

- The official Home chooser granted the role. Pressing Home from Android Settings brought Hyprlauncher to the foreground.
- DocumentsUI imported Midnight from Downloads and exported the working tree there. The exported Lua files matched the source byte for byte.
- After process termination and restart with a looping draft, Midnight was still visible and recovery reported the failed evaluation. Restoring the last working files reproduced the original `init.lua` byte for byte.

## Measured artifact

The debug APK is 28,890,080 bytes (27.55 MiB). Its SHA-256 is `ce36ce2258c1600c5b7d7629ca2f1dac37ec6b9eff6fd82b16110923e0dc4bf4`.

| ABI | Stripped Lua SO bytes | ELF LOAD alignment |
| --- | ---: | --- |
| arm64-v8a | 341,400 | 16 KiB |
| armeabi-v7a | 185,004 | 4 KiB |
| x86_64 | 340,264 | 16 KiB |
| x86 | 360,168 | 4 KiB |

Physical-device startup, reload, CPU, memory, frame time, and refresh-rate performance measurements are pending. The [baseline procedure](../PERFORMANCE.md) defines how to produce and compare them.

## Remaining risks and follow-up

- Run the Android suite on API 29 and on a physical 64-bit device, including a 16 KiB page-size device. Check display-density changes, navigation modes, other SAF providers, and OEM Home-role behavior.
- Profile cold and warm startup, widget recomposition, and large app catalogs on physical hardware.
- Evaluate process isolation for Lua and image preparation. Add native and bundle fuzz regression coverage before distributing configs from untrusted sources.
- Keep API v1 validation stable as Stage 2 adds layouts and workspaces.
