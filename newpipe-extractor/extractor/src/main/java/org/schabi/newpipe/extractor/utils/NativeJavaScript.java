package org.schabi.newpipe.extractor.utils;

import java.util.LinkedHashMap;
import java.util.Map;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

public final class NativeJavaScript {
    private static final int VERSION = 3;
    private static final long ISOLATED_STACK_BYTES = 8L * 1024 * 1024;
    private static final int MAX_HANDLES = 4;

    private static final boolean AVAILABLE = loadLibrary();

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
            return false;
        }
    }

    public static void setCacheDir(@Nonnull final String path) {
        if (!AVAILABLE) {
            return;
        }
        try {
            nativeSetCacheDir(path);
        } catch (final RuntimeException ignored) {
        }
    }

    public static boolean isAvailable() {
        return AVAILABLE;
    }

    public static synchronized void prepare(@Nonnull final String code) {
        handle(code);
    }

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
        }
        final String result = nativeCall(handle(code), functionName, parameters);
        if (result == null) {
            throw new IllegalStateException("Native JavaScript dropped code it just loaded");
        }
        return result;
    }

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
            } catch (final Error e) {
                failure[0] = new IllegalStateException("Native JavaScript failed", e);
            }
        }, "js-isolated", ISOLATED_STACK_BYTES);
        worker.setPriority(Thread.MIN_PRIORITY);
        worker.start();
        try {
            worker.join();
        } catch (final InterruptedException e) {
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
