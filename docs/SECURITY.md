# Sandbox threat model

An imported ZIP may contain malicious Lua, malformed image data, path traversal, or inputs that exhaust memory or CPU. An attacker can control the contents and names of imported files and the script's diagnostics. The launcher trusts its shipped bootstrap, Kotlin schema, native dependencies, and Android APIs. The app's UID and a debug-authorized ADB session are trusted to manage its private files.

## Controls

- The ZIP reader requires `init.lua` at its root. It checks the end-of-directory record and local entry count, rejects duplicate names and path conflicts, bounds compressed and decompressed bytes, and writes only validated relative names. The private tree reader rejects symlinks and reads regular files with `NOFOLLOW_LINKS`.
- The VM receives only byte arrays for Lua source files and the trusted bootstrap. Module names map to paths in that in-memory bundle. `load` runs with text-only mode and imports share a per-evaluation cache.
- Lua has a small allowlist of base, math, UTF-8, string, and table operations. String search is literal. The script environment omits filesystem, OS, package loaders, debug, dynamic load, coroutines, protected calls, reflection, and metatable mutation. The trusted bootstrap uses a private debug source lookup and protected serialization before reporting errors.
- The C allocator limits requested Lua state memory to 8 MiB. Native hooks enforce approximately one million VM instructions, 128 ordinary nested call frames, and a 300 ms monotonic threshold checked at instruction sampling points. Tail recursion remains subject to instruction and time limits. A protected native call catches Lua errors and the state is always closed after an ordinary result.
- Sources are capped at 128 KiB each and 512 KiB in total. Limits include 128 files, 256 scanned entries, eight path segments, 8 MiB per raster, 16 MiB combined content, and 17 MiB compressed ZIP input. The declaration stream has explicit bounds for count, depth, UTF-8 text, and total size. Kotlin revalidates protocol structure, types, supported ranges, package names, and raster paths.
- Wallpaper headers and dimensions are checked before decode. Images are limited to 8192 pixels per side and 24 megapixels source size, and large images are downsampled for rendering.
- Lua runs off the UI thread. The launcher retains its working UI and its previous snapshot while a candidate evaluates. Runtime dispatchers are immutable values scoped to user gestures. There are no event callback runtimes and reload channels conflate pending changes.
- Android's app sandbox and SAF grant boundaries apply. The manifest requests no Internet, broad storage, or privileged permission. AndroidX contributes an app-scoped signature permission for receiver compatibility.

## Limitations

The Lua VM, JNI bridge, and image decoder run in the launcher process. A native memory-safety flaw can crash the launcher or compromise its Android UID. The count hook samples the Lua VM and cannot preempt a C library call, parser step, blocked provider stream, or image decoder. File and output caps plus the selected functions limit that work. The 300 ms threshold is a sampled limit, with wall time outside the VM potentially longer. The Lua allocator counts Lua allocations, excluding JVM storage, native allocator overhead, ZIP buffers, and bitmap memory. The app validates candidate availability across process restarts. Power-loss recovery also depends on the Android filesystem's rename and sync behavior.

Treat these controls as application hardening. Process isolation, fuzzing, and reviewing upstream Lua and image decoder issues remain priorities before offering broadly distributed untrusted config packs. [Lua C API and hooks](https://www.lua.org/manual/5.4/manual.html) · [Android app sandbox](https://source.android.com/docs/security/app-sandbox)
