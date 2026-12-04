# ADR 0001 — PUC Lua 5.4 with a dedicated JNI bridge

Status: accepted for 0.1.0.

| Option | Compatibility and maintenance | Limits and Android trade-offs |
| --- | --- | --- |
| PUC Lua 5.4.9 (MIT) | Reference Lua 5.4. Vendored from the published source archive with its license. | Custom allocator gives per-state accounting and a count hook caps Lua execution. C memory-safety bugs remain possible. One small library per ABI, no JIT. NDK builds arm64-v8a, armeabi-v7a, x86_64, and x86. |
| Cobalt (MIT) | Maintained for CC:Tweaked, based on 5.2 with newer features backported. The repository moved to Codeberg. | JVM-managed memory avoids a custom C boundary. Interrupt support is useful, but a per-interpreter hard allocation cap would require new accounting. A single JVM runtime serves all Android ABIs. |
| LuaJ 3.0.x (MIT) | Lua 5.2 semantics and slower upstream maintenance. | JVM-managed memory and ABI-neutral packaging. Would need a hardened library selection, interrupt enforcement, and custom memory accounting. |
| LuaJava (MIT library) | Maintained binding to multiple interpreters, including PUC Lua 5.4, with Android artifacts. | Its general Java/native interop is broader than the launcher needs. The native option adds both a Java binding and per-ABI binaries. Sandbox policy and a hard per-state heap limit would still need validation or custom integration. |

Choose PUC Lua for portable Lua 5.4 dotfiles and enforceable VM budgets. Kotlin supplies bounded byte arrays and receives a bounded declaration stream. The bridge never gives scripts a handle to Java, filesystem, or Android APIs. Each load creates and closes a state. APK size and execution speed are measured as build and device verification permits.

Sources include the [Lua 5.4 manual](https://www.lua.org/manual/5.4/manual.html), [upstream releases and checksums](https://www.lua.org/ftp/), [Cobalt](https://github.com/cc-tweaked/Cobalt), [LuaJ](https://github.com/luaj/luaj), and [LuaJava](https://github.com/gudzpoz/luajava).
