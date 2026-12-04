package dev.hyprlauncher.config;

/** One call owns one Lua state. Each input pair is an ASCII path and a Lua source file. */
final class NativeLua {
    static {
        System.loadLibrary("launcher_lua");
    }

    private NativeLua() {}

    static native byte[] run(byte[] bootstrap, byte[][] files);
}
