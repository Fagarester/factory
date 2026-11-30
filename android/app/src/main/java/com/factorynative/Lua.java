package com.factorynative;

/**
 * Lua 5.4 through libfnlua.so (fnlua/lua_jni.c, tools/build-lua.sh): the language of the own controls' keys
 * (CustomKeys). A state is a native handle (0: none), used on one thread. Scripts call back with host(name, ...),
 * which comes to the Host registered for the state. Without the library ok() is false (the own controls are off).
 */
final class Lua {
    interface Host {
        /** A host(name, ...) call of a script: Double / Boolean / String / double[] / null back; an exception is a Lua error. */
        Object call(String name, Object[] args);
    }

    private static final boolean OK;
    private static final java.util.Map<Long, Host> hosts = new java.util.HashMap<>();

    static {
        boolean ok;
        try {
            System.loadLibrary("fnlua");
            ok = true;
        } catch (UnsatisfiedLinkError e) {
            ok = false;
        }
        OK = ok;
    }

    private Lua() {}

    static boolean ok() {
        return OK;
    }

    static long open(Host host) {
        if (!OK) return 0;
        long s = create();
        if (s != 0) hosts.put(s, host);
        return s;
    }

    static void close(long s) {
        if (s == 0) return;
        hosts.remove(s);
        destroy(s);
    }

    /** Called by libfnlua for host(name, ...). */
    @SuppressWarnings("unused")
    static Object host(long state, String name, Object[] args) {
        Host h = hosts.get(state);
        if (h == null) throw new IllegalStateException("no host");
        return h.call(name, args);
    }

    private static native long create();

    private static native void destroy(long s);

    /** Runs a chunk: the error text or null. */
    static native String run(long s, String name, String code);

    /** Compiles a chunk only: the syntax error or null. */
    static native String check(long s, String name, String code);

    /** Calls the global function fn(str, a, b, c), if it exists: the error text or null. */
    static native String call(long s, String fn, String str, double a, double b, double c);

    static native long memory(long s);
}
