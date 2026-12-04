# Performance baseline

Use a fixed physical Android device, OS version, refresh rate, APK hash, bundle, and app catalog. Record the build variant, thermal state, test duration, sample count, and whether a run follows a warmup. Repeat each startup or reload scenario at least 20 times and report median and p95. A headless software emulator is suitable for functional checks. Its timings are specific to its host and virtual machine.

| Measurement | Procedure |
| --- | --- |
| Cold start | Force-stop the app, then run `adb shell am start -W -n dev.hyprlauncher/.MainActivity`. Record Android's `LaunchState` and `TotalTime`. Include first-install and returning-process cold starts as separate scenarios. |
| Warm start | Use a Macrobenchmark warm-start scenario, or recreate the activity while keeping the process alive and record runs Android labels `WARM`. Record hot Home returns separately. |
| Config evaluation | In a trace, measure the `Hyprlauncher.config.evaluate` slice for a changed bundle. It covers Lua source parsing and execution, native output decoding, and Kotlin validation. |
| Reload latency | Time `Hyprlauncher.reload` from the worker's evaluation start to snapshot publication. For edit-to-display latency, include the watcher debounce and measure until the first frame showing the changed element. Exercise a valid edit, a failed edit, and repeated edits. |
| Frames | Open the drawer, type searches, scroll, and switch Home repeatedly while capturing Perfetto frame timelines. Inspect jank and p95 frame time at 60 Hz and 120 Hz. Their display intervals are about 16.7 and 8.3 ms. |
| CPU | Capture 60 seconds of process CPU time with `top` or Perfetto. Measure idle on a static home and during the same UI interaction script used for frames. |
| Memory | Run `adb shell dumpsys meminfo dev.hyprlauncher` after launch, after drawer scrolling, and after twenty successful and failed reloads. Record total PSS, native heap, graphics memory when available, and trend. |
| APK size | Measure exact file bytes with `stat -c %s app/build/outputs/apk/debug/app-debug.apk`. Use `unzip -l` to report native library sizes and keep universal and per-ABI sizes separate. |

Example trace and Android counters, with the emulator serial replaced as needed.

```bash
adb -s emulator-5554 shell atrace --async_start -a dev.hyprlauncher -b 16384 gfx view am
# Make a visible Lua edit and open or scroll the drawer.
adb -s emulator-5554 shell atrace --async_stop > /tmp/hyprlauncher.atrace
adb -s emulator-5554 shell dumpsys gfxinfo dev.hyprlauncher framestats
adb -s emulator-5554 shell dumpsys meminfo dev.hyprlauncher
stat -c %s app/build/outputs/apk/debug/app-debug.apk
```

Compose renders snapshots. Lua runs only when a candidate needs evaluation, clock and battery state use Android broadcasts, and catalog and icon work stays off the main thread. The icon cache and work queues are bounded. Consult the [engineering report](engineering/STAGE_0_1.md) for measured artifact data and verification status. [Android frame profiling](https://developer.android.com/topic/performance/vitals/render) · [Android Macrobenchmark](https://developer.android.com/topic/performance/benchmarking/macrobenchmark-overview)
