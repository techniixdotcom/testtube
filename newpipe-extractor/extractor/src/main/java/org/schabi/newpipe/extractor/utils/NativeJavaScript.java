package org.schabi.newpipe.extractor.utils;

import java.util.LinkedHashMap;
import java.util.Map;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * JavaScript in QuickJS, through TestTube's native library ({@code libtesttube_core.so}, built
 * from {@code native/testtube-core}).
 *
 * <p>
 * Rhino started a new context and parsed the code again on every call. For the n parameter that
 * code is the whole player file (a few MB), so every new video paid seconds before it could play.
 * Here each code is evaluated once and kept; later calls only call the function.
 * </p>
 *
 * <p>
 * If the library can't be loaded (unit tests on the JVM, an ABI we don't ship) {@link #isAvailable()}
 * is false and {@link JavaScript} keeps using Rhino.
 * </p>
 */
public final class NativeJavaScript {
    /** 2: {@link #setCacheDir}. */
    private static final int VERSION = 3;
    /** Stack for {@link #runIsolated}: the native side allows its runtime 2 MB, so with room. */
    private static final long ISOLATED_STACK_BYTES = 8L * 1024 * 1024;
    /** As many as the native side keeps (MAX_SOURCES); it tells us when it dropped one anyway. */
    private static final int MAX_HANDLES = 4;

    private static final boolean AVAILABLE = loadLibrary();
    private static volatile boolean enabled = true;

    /** Code to its native handle. Keys are the extractor's own cached strings, so lookups hit
     * String's cached hash and an identity equals. */
    private static final Map<String, Long> HANDLES =
            new LinkedHashMap<>(MAX_HANDLES * 2, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(final Map.Entry<String, Long> eldest) {
                    return size() > MAX_HANDLES;
                }
            };

    private NativeJavaScript() {
    }

    private static boolean loadLibrary() {
        try {
            System.loadLibrary("testtube_core");
            return nativeVersion() == VERSION;
        } catch (final Throwable notThere) {
            // UnsatisfiedLinkError, SecurityException: Rhino it is
            return false;
        }
    }

    /**
     * Folder (app-private) where big code is kept compiled, so the next start loads the player
     * from bytecode instead of parsing it again. Call before the first {@link #prepare}. Never
     * throws: without it the code is just parsed every time.
     */
    public static void setCacheDir(@Nonnull final String path) {
        if (!AVAILABLE) {
            return;
        }
        try {
            nativeSetCacheDir(path);
        } catch (final RuntimeException ignored) {
            // a cache, not needed to play anything
        }
    }

    /** Whether calls go to QuickJS. */
    public static boolean isAvailable() {
        return AVAILABLE && enabled;
    }

    /** Switch QuickJS off (or back on), e.g. to compare with Rhino. */
    public static void setEnabled(final boolean value) {
        enabled = value;
    }

    /**
     * Evaluates {@code code} now, so the first {@link #run} with it doesn't have to. Throws if it
     * doesn't parse or its top level throws.
     */
    public static synchronized void prepare(@Nonnull final String code) {
        handle(code);
    }

    /** Throws if {@code code} doesn't parse. Doesn't run or keep anything. */
    public static void check(@Nonnull final String code) {
        nativeCheck(code);
    }

    @Nonnull
    public static synchronized String run(@Nonnull final String code,
                                          @Nonnull final String functionName,
                                          @Nonnull final String... parameters) {
        final Long known = HANDLES.get(code);
        if (known != null) {
            final String result = nativeCall(known, functionName, parameters);
            if (result != null) {
                return result;
            }
            // dropped on the native side: load it again below
        }
        final String result = nativeCall(handle(code), functionName, parameters);
        if (result == null) {
            throw new IllegalStateException("Native JavaScript dropped code it just loaded");
        }
        return result;
    }

    /**
     * Runs slow one-off code (like yt-dlp's solver parsing a whole player) in its own QuickJS
     * runtime, without blocking or bloating the shared one; its memory is freed when it returns.
     * Runs on its own thread with a big stack, as the code may recurse deeply; this one waits.
     *
     * @throws IllegalStateException if the native library isn't there or the code fails
     */
    @Nonnull
    public static String runIsolated(@Nonnull final String code,
                                     @Nonnull final String functionName,
                                     @Nonnull final String... parameters)
            throws InterruptedException {
        if (!isAvailable()) {
            throw new IllegalStateException("Native JavaScript is not available");
        }
        final String[] result = new String[1];
        final RuntimeException[] failure = new RuntimeException[1];
        final Thread worker = new Thread(null, () -> {
            try {
                result[0] = nativeRunIsolated(code, functionName, parameters);
            } catch (final RuntimeException e) {
                failure[0] = e;
            }
        }, "js-isolated", ISOLATED_STACK_BYTES);
        worker.setPriority(Thread.MIN_PRIORITY);
        worker.start();
        try {
            worker.join();
        } catch (final InterruptedException e) {
            // the native call has its own time limit and ends on its own
            Thread.currentThread().interrupt();
            throw e;
        }
        if (failure[0] != null) {
            throw failure[0];
        }
        if (result[0] == null) {
            throw new IllegalStateException("Native JavaScript returned nothing");
        }
        return result[0];
    }

    /** Forgets everything evaluated so far, freeing its memory. */
    public static synchronized void clear() {
        HANDLES.clear();
        if (AVAILABLE) {
            nativeClear();
        }
    }

    private static long handle(@Nonnull final String code) {
        final long handle = nativeLoad(code);
        HANDLES.put(code, handle);
        return handle;
    }

    private static native int nativeVersion();

    private static native long nativeLoad(@Nonnull String code);

    @Nullable
    private static native String nativeCall(long handle, @Nonnull String functionName,
                                            @Nonnull String[] parameters);

    private static native void nativeCheck(@Nonnull String code);

    @Nonnull
    private static native String nativeRunIsolated(@Nonnull String code,
                                                   @Nonnull String functionName,
                                                   @Nonnull String[] parameters);

    private static native void nativeClear();

    private static native void nativeSetCacheDir(@Nonnull String path);
}
