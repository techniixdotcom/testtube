package com.testtube.app.util;

import android.app.Activity;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.ActivityCompat;

/**
 * Storage permission for downloads, only asked on Android 9 and older. What asked for it waits
 * until it's answered and runs if granted. One per activity.
 */
public final class StoragePermissionRequest {
	@Nullable
	private Runnable pending;

	public void request(@NonNull Activity activity, @NonNull Runnable onGranted) {
		if (!PermissionUtils.needsLegacyStoragePermission() || PermissionUtils.hasDownloadStoragePermission(activity)) {
			onGranted.run();
			return;
		}
		pending = onGranted;
		ActivityCompat.requestPermissions(activity, PermissionUtils.downloadStoragePermissions(),
						PermissionUtils.REQUEST_STORAGE_PERMISSION);
	}

	/** Passed on from the activity's onRequestPermissionsResult. */
	public void onResult(int requestCode, @NonNull int[] grantResults) {
		if (requestCode != PermissionUtils.REQUEST_STORAGE_PERMISSION) return;
		Runnable action = pending;
		pending = null;
		if (action != null && PermissionUtils.allGranted(grantResults)) action.run();
	}
}
