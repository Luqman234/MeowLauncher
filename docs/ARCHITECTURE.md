# Architecture

```
SAF ZIP / packaged example / private working directory
                     |
               ConfigBundle
                     |
    bounded Lua 5.4 VM -> API call stream -> Kotlin schema
                     |
          asset validation and preparation
                     |
     atomic last-good bundle -> StateFlow<ConfigState>
                     |
             Compose HOME activity
           /          |           \
     LauncherApps   gestures   clock / battery broadcasts
```

## Modules

- `config-engine` is a JVM Kotlin module. `ConfigBundle` captures a bounded tree in memory. `LuaEvaluator` calls the C evaluator, decodes a bounded typed protocol, and validates API v1. `ConfigStore` and `ConfigSession` implement persistence and transaction coordination. Host tests use the same JNI implementation as Android.
- `app/src/main/cpp` builds PUC Lua 5.4.9 and the JNI adapter with CMake. Each evaluation creates one state and closes it before returning its result.
- `app` owns activity lifecycle, the file observer, coroutine dispatch, wallpaper decoding, Compose, gesture handling, broadcasts, the app catalog, and Android system actions. APIs in Lua return declarations. Kotlin handles launches and drawers in response to user input.

## Reload and recovery

The process owns a single configuration dispatcher. A conflated channel serializes reload requests and a foreground observer emits debounced change signals. Explicit imports, example switches, and exports use the same dispatcher. The configuration session serializes access even when called directly by host tests.

A candidate is read from a bounded byte snapshot, evaluated in a fresh VM, validated, and decoded before commit. An install stages working files in a sibling directory and swaps them into place. The last-good bundle stores both the accepted declaration stream and the source ZIP in one synced file, replaced by an atomic same-filesystem rename. A failed persistence write restores the previous working tree when the filesystem allows rollback. A local edit is already a draft on disk. On failure, the active configuration and last-good bundle remain available. A previous directory left by an interrupted swap is reconciled on restart. Startup revalidates the accepted declarations and prepares the assets before trying the draft. Restoring the accepted configuration does not re-execute its Lua.

Each successful commit publishes one state containing the complete immutable configuration and prepared wallpaper. Failed loads attach a diagnostic while retaining the previous snapshot. Equality by source fingerprint lets the session reuse a committed snapshot and its assets. Lua has no persistent event handler or frame-rendering path. App, recovery, and default-role controls belong to Kotlin and remain available through configuration failures.

## Android surface

`MainActivity` accepts the standard HOME and LAUNCHER intents. `RoleManager` provides the user-confirmed Home role flow. `LauncherApps` discovers and starts personal-profile activities and reports package changes. A package visibility query for MAIN/LAUNCHER filters system-generated details entries. The app uses a bounded icon cache plus foreground lifecycle subscriptions, and Compose uses safe drawing and IME insets. Configuration uses dp for dimensions and sp for text. The home stage uses nine anchor regions and scrollable overflow for stacked widgets.

Android controls activity resolution, user and profile access, system gestures, Recents, and system surfaces. Device launchers and navigation behavior can vary by OEM. References include [RoleManager](https://developer.android.com/reference/android/app/role/RoleManager), [LauncherApps](https://developer.android.com/reference/android/content/pm/LauncherApps), and [package visibility](https://developer.android.com/training/package-visibility/declaring).
