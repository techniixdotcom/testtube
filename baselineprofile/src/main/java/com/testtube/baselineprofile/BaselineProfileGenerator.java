package com.testtube.baselineprofile;

import android.os.SystemClock;

import androidx.benchmark.macro.MacrobenchmarkScope;
import androidx.benchmark.macro.junit4.BaselineProfileRule;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.Direction;
import androidx.test.uiautomator.StaleObjectException;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import kotlin.Unit;

/**
 * Opens TestTube the way people do and records the code that runs. Startup goes into the startup
 * profile (DEX layout); scrolling Home and opening a video only into the baseline profile.
 * Network-dependent steps are skipped when nothing loads, the profile is still recorded.
 */
@RunWith(AndroidJUnit4.class)
public class BaselineProfileGenerator {
	/** Resource ids keep the app's namespace, whatever the application id is. */
	private static final String RES = "com.testtube.app";
	/** app/build.gradle.kts: nonMinifiedRelease's applicationIdSuffix. */
	private static final String TARGET_APP_ID = RES + ".profile";
	private static final long LIST_TIMEOUT_MS = 20_000L;
	private static final long DIALOG_TIMEOUT_MS = 3_000L;
	private static final long WATCH_MS = 8_000L;

	@Rule
	public final BaselineProfileRule rule = new BaselineProfileRule();

	@Test
	public void startup() {
		rule.collect(targetAppId(), 15, 3, "startup", true, false, line -> true, scope -> {
			open(scope);
			waitForList(scope.getDevice());
			return Unit.INSTANCE;
		});
	}

	@Test
	public void browseAndWatch() {
		rule.collect(targetAppId(), 10, 3, "watch", false, false, line -> true, scope -> {
			open(scope);
			UiDevice device = scope.getDevice();
			UiObject2 list = waitForList(device);
			if (list == null) return Unit.INSTANCE;
			try {
				list.setGestureMargin(device.getDisplayWidth() / 5);
				list.fling(Direction.DOWN);
				device.waitForIdle();
				list.fling(Direction.UP);
				device.waitForIdle();
				UiObject2 item = list.findObject(By.clickable(true));
				if (item != null) {
					item.click();
					device.wait(Until.hasObject(By.res(RES, "playerView")), LIST_TIMEOUT_MS);
					SystemClock.sleep(WATCH_MS);
					device.pressBack();
					device.waitForIdle();
				}
			} catch (StaleObjectException ignored) {
				// the list redrew under us, this iteration still recorded most of it
			}
			return Unit.INSTANCE;
		});
	}

	private static void open(MacrobenchmarkScope scope) {
		scope.pressHome(300L);
		scope.startActivityAndWait(intent -> Unit.INSTANCE);
		dismissDialogs(scope.getDevice());
	}

	/**
	 * The first start shows the welcome settings and the "open links here" offer. "Later" where
	 * there is one, otherwise the only button (welcome's Start). Later starts show neither.
	 */
	private static void dismissDialogs(UiDevice device) {
		for (int i = 0; i < 3; i++) {
			UiObject2 later = device.wait(Until.findObject(By.res("android", "button2")), DIALOG_TIMEOUT_MS);
			UiObject2 button = later != null ? later : device.findObject(By.res("android", "button1"));
			if (button == null) return;
			try {
				button.click();
			} catch (StaleObjectException ignored) {
				// closed by itself meanwhile
			}
			device.waitForIdle();
		}
	}

	/** Home's list once it has something in it, or null if it stayed empty (offline). */
	private static UiObject2 waitForList(UiDevice device) {
		UiObject2 list = device.wait(Until.findObject(By.res(RES, "browser_list")), LIST_TIMEOUT_MS);
		if (list == null) return null;
		long until = SystemClock.uptimeMillis() + LIST_TIMEOUT_MS;
		while (SystemClock.uptimeMillis() < until) {
			try {
				if (list.getChildCount() > 0) return list;
			} catch (StaleObjectException e) {
				list = device.findObject(By.res(RES, "browser_list"));
				if (list == null) return null;
			}
			SystemClock.sleep(250);
		}
		return null;
	}

	/** The recorded copy; -e targetAppId overrides it. */
	private static String targetAppId() {
		String id = InstrumentationRegistry.getArguments().getString("targetAppId");
		return id == null || id.isEmpty() ? TARGET_APP_ID : id;
	}
}
