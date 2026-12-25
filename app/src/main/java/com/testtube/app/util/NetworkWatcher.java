package com.testtube.app.util;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.MainThread;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.concurrent.CopyOnWriteArrayList;

public final class NetworkWatcher {
	private static final String TAG = "NetworkWatcher";
	private static final long SETTLE_MS = 2_000L;

	public interface Listener {
		@MainThread
		void onNetworkTypeChanged(boolean mobile);
	}

	@NonNull
	private final Handler main = new Handler(Looper.getMainLooper());
	@NonNull
	private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
	private volatile boolean mobile;
	private volatile boolean pendingMobile;
	private volatile boolean online = true;
	@Nullable
	private volatile Runnable onceOnline;
	@NonNull
	private final Runnable settle = this::settle;
	@NonNull
	private final Runnable backOnline = this::backOnline;

	public NetworkWatcher(@NonNull Context context) {
		ConnectivityManager connectivity = context.getSystemService(ConnectivityManager.class);
		if (connectivity == null) return;
		try {
			mobile = isMobile(connectivity.getNetworkCapabilities(connectivity.getActiveNetwork()));
			pendingMobile = mobile;
			boolean connected = connectivity.getActiveNetwork() != null;
			connectivity.registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback() {
				@Override
				public void onAvailable(@NonNull Network network) {
					online = true;
					main.removeCallbacks(backOnline);
					main.postDelayed(backOnline, SETTLE_MS);
				}

				@Override
				public void onLost(@NonNull Network network) {
					online = false;
					main.removeCallbacks(backOnline);
				}

				@Override
				public void onCapabilitiesChanged(@NonNull Network network, @NonNull NetworkCapabilities capabilities) {
					update(isMobile(capabilities));
				}
			}, main);
			online = connected;
		} catch (RuntimeException e) {
			Log.w(TAG, "network changes won't be noticed", e);
		}
	}

	public boolean isMobile() {
		return mobile;
	}

	public boolean isOnline() {
		return online;
	}

	@MainThread
	public void whenOnline(@Nullable Runnable task) {
		onceOnline = task;
	}

	public void addListener(@NonNull Listener listener) {
		listeners.addIfAbsent(listener);
	}

	public void removeListener(@NonNull Listener listener) {
		listeners.remove(listener);
	}

	private void update(boolean nowMobile) {
		pendingMobile = nowMobile;
		main.removeCallbacks(settle);
		main.postDelayed(settle, SETTLE_MS);
	}

	private void backOnline() {
		Runnable task = onceOnline;
		onceOnline = null;
		if (task != null) task.run();
	}

	private void settle() {
		boolean nowMobile = pendingMobile;
		if (nowMobile == mobile) return;
		mobile = nowMobile;
		for (Listener listener : listeners) {
			listener.onNetworkTypeChanged(nowMobile);
		}
	}

	private static boolean isMobile(@Nullable NetworkCapabilities capabilities) {
		if (capabilities == null) return false;
		if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
						|| capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
			return false;
		}
		if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return true;
		return !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
	}
}
