package com.testtube.app.extractor;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.concurrent.Callable;

public final class ExtractionSessionScope {
	private static final InheritableThreadLocal<ExtractionSession> SESSION = new InheritableThreadLocal<>();

	public ExtractionSessionScope() {
	}

	public static void detachCurrentThread() {
		SESSION.remove();
	}

	@Nullable
	public ExtractionSession get() {
		return SESSION.get();
	}

	public void set(@Nullable ExtractionSession session) {
		if (session == null) {
			SESSION.remove();
			return;
		}
		SESSION.set(session);
	}

	@NonNull
	public <T> Callable<T> bind(@NonNull Callable<T> work) {
		ExtractionSession captured = SESSION.get();
		return () -> {
			ExtractionSession previous = SESSION.get();
			set(captured);
			try {
				return work.call();
			} finally {
				set(previous);
			}
		};
	}
}
