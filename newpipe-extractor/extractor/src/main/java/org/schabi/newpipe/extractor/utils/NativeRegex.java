package org.schabi.newpipe.extractor.utils;

import java.lang.ref.WeakReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

public final class NativeRegex {
    private static final int VERSION = 2;
    static final int MIN_NATIVE_LENGTH = 64 * 1024;

    private static final long NO_MATCH = -1;
    private static final long UNSUPPORTED = -2;
    private static final long TEXT_DROPPED = -3;

    private static final boolean AVAILABLE = loadLibrary();

    @Nonnull
    private static WeakReference<String> loadedText = new WeakReference<>(null);
    private static long loadedHandle;

    private NativeRegex() {
    }

    private static boolean loadLibrary() {
        try {
            System.loadLibrary("testtube_core");
            return nativeVersion() == VERSION;
        } catch (final Throwable notThere) {
            return false;
        }
    }

    public static boolean isAvailable() {
        return AVAILABLE;
    }

    @Nullable
    public static Matcher find(@Nonnull final Pattern pattern, final String input) {
        final Matcher matcher = pattern.matcher(input);
        if (input.length() >= MIN_NATIVE_LENGTH && isAvailable()) {
            final long start = firstPossibleMatch(pattern, input);
            if (start == NO_MATCH) {
                return null;
            }
            if (start >= 0 && start <= input.length()) {
                return matcher.find((int) start) ? matcher : null;
            }
        }
        return matcher.find() ? matcher : null;
    }

    public static synchronized void clear() {
        loadedText = new WeakReference<>(null);
        loadedHandle = 0;
        if (AVAILABLE) {
            nativeClear();
        }
    }

    private static synchronized long firstPossibleMatch(@Nonnull final Pattern pattern,
                                                        @Nonnull final String input) {
        try {
            for (int attempt = 0; attempt < 2; attempt++) {
                if (loadedText.get() != input) {
                    loadedHandle = nativeLoadText(input);
                    loadedText = new WeakReference<>(input);
                }
                final long result = nativeFind(loadedHandle, pattern.pattern(), pattern.flags());
                if (result != TEXT_DROPPED) {
                    return result;
                }
                loadedText = new WeakReference<>(null);
            }
        } catch (final RuntimeException nativeFailed) {
        }
        return UNSUPPORTED;
    }

    private static native int nativeVersion();

    private static native long nativeLoadText(@Nonnull String text);

    private static native long nativeFind(long text, @Nonnull String pattern, int flags);

    private static native void nativeClear();
}
