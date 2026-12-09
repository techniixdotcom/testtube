package com.testtube.app.extractor;

import android.content.Context;
import android.content.pm.PackageManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.tencent.mmkv.MMKV;

import org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager;

public final class PlayerFunctionStore implements YoutubeJavaScriptPlayerManager.PersistentCache {
	private static final String STORE_ID = "testtube_player_functions";
	private static final String KEY_INSTALLED = "installed";

	@NonNull
	private final MMKV store = MMKV.mmkvWithID(STORE_ID);

	public PlayerFunctionStore(@NonNull Context context) {
		long installed = installed(context);
		if (store.decodeLong(KEY_INSTALLED, Long.MIN_VALUE) != installed) {
			store.clearAll();
			store.encode(KEY_INSTALLED, installed);
		}
	}

	@Nullable
	@Override
	public String read(@NonNull String key) {
		return store.decodeString(key, null);
	}

	@Override
	public void write(@NonNull String key, @NonNull String value) {
		store.encode(key, value);
	}

	private static long installed(@NonNull Context context) {
		try {
			return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).lastUpdateTime;
		} catch (PackageManager.NameNotFoundException e) {
			return 0L;
		}
	}
}
