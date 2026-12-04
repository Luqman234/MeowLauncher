# Development on Arch Linux

## Toolchain

The project pins JDK 17, Gradle 8.13, Android Gradle Plugin 8.13.2, Kotlin 2.2.21, Android SDK platform 36, Build Tools 36.0.0, Android NDK r28c, and Android SDK CMake 3.22.1. The app targets API 36 and supports API 29+. A C compiler and host CMake are required for the JVM/JNI tests. The Gradle wrapper supplies Gradle, and the Kotlin plugin supplies the compiler.

Use the Arch packages if these tools are missing, or point the variables to a local JDK and SDK. The SDK and its packages can be installed into your user directory. [Arch Android tooling](https://wiki.archlinux.org/title/Android) · [AGP 8.13 compatibility](https://developer.android.com/build/releases/agp-8-13-0-release-notes)

```bash
sudo pacman -S --needed jdk17-openjdk base-devel cmake curl unzip zip
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk
export ANDROID_HOME="$HOME/Android/Sdk"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$PATH"

sdk_stage="$(mktemp -d)"
curl -fL https://dl.google.com/android/repository/commandlinetools-linux-15859902_latest.zip -o "$sdk_stage/cmdline.zip"
printf '%s  %s\n' 4e4c464f145a7512b57d088ac6c278c03c9eea610886b35a5e0804e74eedf583 "$sdk_stage/cmdline.zip" | sha256sum -c
unzip -q "$sdk_stage/cmdline.zip" -d "$sdk_stage"
mkdir -p "$ANDROID_HOME/cmdline-tools"
mv "$sdk_stage/cmdline-tools" "$ANDROID_HOME/cmdline-tools/latest"
sdkmanager --licenses
sdkmanager 'platforms;android-36' 'build-tools;36.0.0' 'ndk;28.2.13676358' 'cmake;3.22.1' 'platform-tools'

java -version
cmake --version
adb version
./gradlew --version
```

Use the extraction commands for a fresh SDK tools directory. The upstream download page publishes the command-line tools checksum. The wrapper verifies the Gradle distribution, and the Lua source is vendored. Gradle requires network access for the initial dependency download, and the finished app runs offline. [Android downloads and checksums](https://developer.android.com/studio#command-line-tools-only) · [Gradle checksums](https://gradle.org/release-checksums/)

## Build, test, and inspect

```bash
./gradlew :config-engine:test :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest
apk=app/build/outputs/apk/debug/app-debug.apk
tools="$ANDROID_HOME/build-tools/36.0.0"
"$tools/apksigner" verify --verbose "$apk"
"$tools/aapt2" dump badging "$apk"
"$tools/aapt2" dump xmltree --file AndroidManifest.xml "$apk"
"$tools/zipalign" -c -P 16 -v 4 "$apk"
unzip -l "$apk" | rg 'lib/.+\.so|assets/examples/'
```

The host test report is `config-engine/build/reports/tests/test/index.html`. The lint report is `app/build/reports/lint-results-debug.html`. To verify loadable ELF segments, extract each `lib/<abi>/liblauncher_lua.so` and inspect the `LOAD` alignment with `llvm-readelf -lW` from the NDK. NDK r28c defaults to 16 KiB-compatible alignment for 64-bit ABIs. [Android page-size verification](https://developer.android.com/guide/practices/page-sizes)

## Emulator and Android checks

```bash
sdkmanager 'emulator' 'system-images;android-36;default;x86_64'
avdmanager list device
avdmanager create avd --name HyprlauncherApi36 --package 'system-images;android-36;default;x86_64' --device pixel_2
"$ANDROID_HOME/emulator/emulator" -accel-check
"$ANDROID_HOME/emulator/emulator" -avd HyprlauncherApi36 -gpu auto
```

On Hyprland the emulator can run headless with `-no-window -gpu swiftshader_indirect`. A configured KVM device substantially improves x86_64 emulation. Wait for `adb -s emulator-5554 shell getprop sys.boot_completed` to print `1`.

```bash
./scripts/test-emulator.sh emulator-5554
adb -s emulator-5554 shell am start -n dev.hyprlauncher/.MainActivity
adb -s emulator-5554 logcat -s AndroidRuntime ActivityTaskManager
```

The emulator script installs the app, instrumentation APK, and a disposable package-event fixture. It runs discovery, launch, missing app, search, HOME resolution, orientation, recreation, recovery, example, gesture, watch/reload, rollback, and package-event checks. `ANDROID_SERIAL=emulator-5554 ./gradlew :app:connectedDebugAndroidTest` also runs the instrumentation suite, with the fixture-dependent test skipped unless the script supplies its fixture.

For a Home-role smoke test, open the launcher, choose **Recovery → Set as default Home app**, and approve Android's picker. From a different app press Home and confirm that Hyprlauncher takes focus. Test DocumentsUI with a local ZIP and an export destination, and use [the configuration guide](CONFIGURATION.md) for debug-build editing. Try a bad `init.lua`, open recovery, and restart the app to verify the last-good snapshot survives while the draft still reports its error.
