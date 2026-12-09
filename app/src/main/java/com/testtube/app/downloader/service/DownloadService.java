package com.testtube.app.downloader.service;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import androidx.media3.common.util.UnstableApi;

import com.testtube.app.AppGraph;
import com.testtube.app.R;
import com.testtube.app.downloader.core.DownloadListener;
import com.testtube.app.downloader.core.DownloadTaskIdHelper;
import com.testtube.app.downloader.core.Task;
import com.testtube.app.downloader.core.TestTubeDownloader;
import com.testtube.app.downloader.core.history.DownloadHistoryRepository;
import com.testtube.app.downloader.core.history.DownloadRecord;
import com.testtube.app.downloader.core.history.DownloadStatus;
import com.testtube.app.downloader.core.history.DownloadType;
import com.testtube.app.ui.MainActivity;
import com.testtube.app.util.DownloadStorageUtils;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@UnstableApi
public class DownloadService extends Service {
	private static final String TAG = "DownloadService";
	public static final String ACTION_DOWNLOAD_RECORD_UPDATED = "com.testtube.app.action.DOWNLOAD_RECORD_UPDATED";
	public static final String ACTION_OPEN_DOWNLOADS = "OPEN_DOWNLOADS";
	public static final String EXTRA_TASK_ID = "extra_task_id";
	private static final String CHANNEL_ID = "download_channel";
	private static final int NOTIFICATION_ID = 1001;
	private final Set<String> activeIds = ConcurrentHashMap.newKeySet();
	private final Map<String, String> activeNames = new ConcurrentHashMap<>();
	private TestTubeDownloader downloader;
	private DownloadHistoryRepository historyRepository;
	private NotificationManager notificationManager;
	private NotificationCompat.Builder notificationBuilder;

	private static DownloadType inferType(@NonNull Task task) {
		if (task.thumbnail() != null) return DownloadType.THUMBNAIL;
		if (task.subtitle() != null) return DownloadType.SUBTITLE;
		if (task.video() != null) return DownloadType.VIDEO;
		return DownloadType.AUDIO;
	}

	private static File expectedOutputFile(@NonNull Task task, @NonNull DownloadType type) {
		return switch (type) {
			case PLAYLIST -> new File(task.desDir(), task.fileName());
			case THUMBNAIL -> new File(task.desDir(), task.fileName() + ".jpg");
			case SUBTITLE ->
							new File(task.desDir(), task.fileName() + "." + task.subtitle().getExtension());
			case VIDEO -> new File(task.desDir(), task.fileName() + ".mp4");
			case AUDIO -> new File(task.desDir(), task.fileName() + ".m4a");
		};
	}

	private static boolean isRunningState(@NonNull DownloadStatus status) {
		return status == DownloadStatus.RUNNING
						|| status == DownloadStatus.MERGING
						|| status == DownloadStatus.QUEUED;
	}

	@Override
	public void onCreate() {
		super.onCreate();
		AppGraph app = AppGraph.of(this);
		downloader = app.downloader();
		historyRepository = app.downloadHistory();
		notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
		createNotificationChannel();
	}

	private void createNotificationChannel() {
		NotificationChannel channel = new NotificationChannel(CHANNEL_ID, getString(R.string.library_downloads),
						NotificationManager.IMPORTANCE_DEFAULT);
		channel.setDescription(getString(R.string.notification_channel_downloads_description));
		channel.setSound(null, null);
		notificationManager.createNotificationChannel(channel);
	}

	@Nullable
	@Override
	public IBinder onBind(@NonNull Intent intent) {
		return new DownloadBinder();
	}

	@Override
	public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
		if (activeIds.isEmpty()) stopSelf();
		return START_NOT_STICKY;
	}

	public synchronized void download(@NonNull List<Task> tasks) {
		if (tasks.isEmpty()) return;
		try {
			ContextCompat.startForegroundService(this, new Intent(this, DownloadService.class));
		} catch (IllegalStateException e) {
			Log.w(TAG, "download service not started: " + e.getMessage());
		}
		initNotification();
		for (Task task : tasks) {
			startTask(task);
		}
	}

	public void upsertPlaylistRecord(@NonNull DownloadRecord record) {
		historyRepository.upsert(record);
		broadcastRecordUpdated(record.getTaskId());
	}

	public void refreshPlaylistRecord(@NonNull String taskId) {
		updateParentRecord(taskId);
	}

	private void startTask(@NonNull Task task) {
		String taskId = task.videoId();
		if (!activeIds.add(taskId)) return;
		DownloadType type = inferType(task);
		File expectedOut = expectedOutputFile(task, type);
		long now = System.currentTimeMillis();

		DownloadRecord prev = historyRepository.findByTaskId(taskId);
		long createdAt = prev != null ? prev.getCreatedAt() : now;
		DownloadRecord record = new DownloadRecord();
		record.setTaskId(taskId);
		record.setVideoId(DownloadTaskIdHelper.extractVidId(taskId));
		record.setType(type);
		record.setStatus(DownloadStatus.RUNNING);
		record.setProgress(0);
		record.setFileName(task.fileName());
		record.setOutputPath(expectedOut.getAbsolutePath());
		record.setCreatedAt(createdAt);
		record.setUpdatedAt(now);
		record.setDownloadedSize(0L);
		record.setTotalSize(0L);
		record.setParentId(task.parentId());
		record.setTitle(task.title() == null || task.title().isBlank() ? task.fileName() : task.title());
		record.setThumbnailUrl(task.thumbUrl());
		historyRepository.upsert(record);
		broadcastRecordUpdated(taskId);
		updateParentRecord(record.getParentId());
		activeNames.put(taskId, task.fileName());

		downloader.setCallback(taskId, new DownloadListener() {
			@Override
			public void onProgress(int progress, long downloaded, long total) {
				updateRecordProgress(taskId, progress, downloaded, total, DownloadStatus.RUNNING);
				updateNotificationProgress(task.fileName(), progress);
			}

			@Override
			public void onComplete(File file) {
				long fileSize = file.length();
				try {
					String outputReference = DownloadStorageUtils.publishToDownloads(DownloadService.this, file, file.getName());
					markRecordCompleted(taskId, outputReference, fileSize);
					onTaskCompleted(taskId, file.getName(), true);
				} catch (Exception e) {
					Log.w(TAG, "could not save the download " + taskId, e);
					updateRecordProgress(taskId, -1, -1, -1, DownloadStatus.FAILED);
					onTaskCompleted(taskId, task.fileName(), false);
				}
			}

			@Override
			public void onError(Exception error) {
				Log.w(TAG, "download failed " + taskId, error);
				updateRecordProgress(taskId, -1, -1, -1, DownloadStatus.FAILED);
				onTaskCompleted(taskId, task.fileName(), false);
			}

			@Override
			public void onCancel() {
				updateRecordProgress(taskId, -1, -1, -1, DownloadStatus.CANCELED);
				onTaskCancelled(taskId);
			}

			@Override
			public void onMerge() {
				updateRecordProgress(taskId, -1, -1, -1, DownloadStatus.MERGING);
				updateNotificationMerging(task.fileName());
			}
		});
		downloader.download(task);
	}

	public void cancel(@NonNull String taskId) {
		settleCanceledRecord(taskId);
		downloader.cancel(taskId);
	}

	public boolean pause(@NonNull String taskId) {
		if (!downloader.pause(taskId)) return false;
		updateRecordProgress(taskId, -1, -1, -1, DownloadStatus.PAUSED);
		return true;
	}

	public boolean resume(@NonNull String taskId) {
		if (!downloader.resume(taskId)) return false;
		updateRecordProgress(taskId, -1, -1, -1, DownloadStatus.RUNNING);
		return true;
	}

	private void settleCanceledRecord(@NonNull String taskId) {
		DownloadRecord record = historyRepository.findByTaskId(taskId);
		if (record == null) {
			onTaskCancelled(taskId);
			return;
		}
		if (record.getStatus() != DownloadStatus.COMPLETED
						&& record.getStatus() != DownloadStatus.CANCELED) {
			record.setStatus(DownloadStatus.CANCELED);
			record.setUpdatedAt(System.currentTimeMillis());
			historyRepository.upsert(record);
			broadcastRecordUpdated(taskId);
			updateParentRecord(record.getParentId());
		}
		onTaskCancelled(taskId);
	}

	private void updateRecordProgress(String taskId, int p, long d, long t, DownloadStatus status) {
		DownloadRecord record = historyRepository.findByTaskId(taskId);
		if (record == null) return;
		if (p >= 0) record.setProgress(p);
		if (d >= 0) record.setDownloadedSize(d);
		if (t >= 0) record.setTotalSize(t);
		record.setStatus(status);
		record.setUpdatedAt(System.currentTimeMillis());
		historyRepository.upsert(record);
		broadcastRecordUpdated(taskId);
		updateParentRecord(record.getParentId());
	}

	private void markRecordCompleted(@NonNull String taskId, @NonNull String outputReference, long fileSize) {
		DownloadRecord record = historyRepository.findByTaskId(taskId);
		if (record == null) return;
		record.setProgress(100);
		record.setDownloadedSize(fileSize);
		record.setTotalSize(fileSize);
		record.setOutputPath(outputReference);
		record.setStatus(DownloadStatus.COMPLETED);
		record.setUpdatedAt(System.currentTimeMillis());
		historyRepository.upsert(record);
		broadcastRecordUpdated(taskId);
		updateParentRecord(record.getParentId());
	}

	private void updateParentRecord(@Nullable String parentId) {
		if (parentId == null || parentId.isBlank()) return;
		DownloadRecord parent = historyRepository.findByTaskId(parentId);
		if (parent == null) return;
		List<DownloadRecord> children = historyRepository.getChildrenSorted(parentId);
		Map<String, DownloadStatus> itemStates = new LinkedHashMap<>();
		for (DownloadRecord child : children) {
			itemStates.merge(
							DownloadTaskIdHelper.extractItemKey(child.getTaskId()),
							child.getStatus(),
							(left, right) -> {
								if (isRunningState(left) || isRunningState(right)) {
									return DownloadStatus.RUNNING;
								}
								if (left == DownloadStatus.PAUSED || right == DownloadStatus.PAUSED)
									return DownloadStatus.PAUSED;
								if (left == DownloadStatus.FAILED || right == DownloadStatus.FAILED)
									return DownloadStatus.FAILED;
								if (left == DownloadStatus.CANCELED || right == DownloadStatus.CANCELED)
									return DownloadStatus.CANCELED;
								if (left == DownloadStatus.COMPLETED && right == DownloadStatus.COMPLETED)
									return DownloadStatus.COMPLETED;
								return right;
							});
		}

		int itemCount = Math.max(parent.getItemCount(), itemStates.size());
		int missingCount = Math.max(0, itemCount - itemStates.size());
		int done = 0;
		int failed = 0;
		int canceled = 0;
		int running = 0;
		int paused = 0;
		for (DownloadStatus status : itemStates.values()) {
			switch (status) {
				case COMPLETED -> done++;
				case FAILED -> failed++;
				case CANCELED -> canceled++;
				case PAUSED -> paused++;
				default -> running++;
			}
		}
		if (parent.isSealed()) failed += missingCount;
		else running += missingCount;

		parent.setItemCount(itemCount);
		parent.setDoneCount(done);
		parent.setFailedCount(failed + canceled);
		parent.setRunningCount(running);
		parent.setProgress(itemCount == 0 ? 0 : Math.min(100, (done * 100) / itemCount));
		parent.setUpdatedAt(System.currentTimeMillis());
		if (running > 0 || itemStates.size() < itemCount) {
			parent.setStatus(DownloadStatus.RUNNING);
		} else if (paused > 0) {
			parent.setStatus(DownloadStatus.PAUSED);
		} else if (done >= itemCount && itemCount > 0) {
			parent.setStatus(DownloadStatus.COMPLETED);
		} else if (failed == 0 && canceled > 0 && done + canceled >= itemCount) {
			parent.setStatus(DownloadStatus.CANCELED);
		} else if (failed > 0) {
			parent.setStatus(DownloadStatus.FAILED);
		} else {
			parent.setStatus(DownloadStatus.QUEUED);
		}
		historyRepository.upsert(parent);
		broadcastRecordUpdated(parentId);
	}

	private synchronized void initNotification() {
		notificationBuilder = new NotificationCompat.Builder(this, CHANNEL_ID)
						.setSmallIcon(R.drawable.ic_notification)
						.setContentTitle(getString(R.string.preparing_download))
						.setContentIntent(createContentIntent())
						.setPriority(NotificationCompat.PRIORITY_DEFAULT)
						.setOngoing(true);

		try {
			if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
				startForeground(NOTIFICATION_ID, notificationBuilder.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
			} else {
				startForeground(NOTIFICATION_ID, notificationBuilder.build());
			}
		} catch (IllegalStateException e) {
			Log.w(TAG, "download notification not in the foreground: " + e.getMessage());
			notificationManager.notify(NOTIFICATION_ID, notificationBuilder.build());
		}
	}

	@Override
	public void onTimeout(int startId, int fgsType) {
		stopForeground(STOP_FOREGROUND_DETACH);
		stopSelf();
	}

	private synchronized void updateNotificationProgress(String fileName, int progress) {
		if (notificationBuilder != null) {
			notificationBuilder.setContentTitle(getString(R.string.downloading_file, fileName))
							.setContentText(getString(R.string.percent_value, progress))
							.setOngoing(true)
							.setProgress(100, progress, false);
			notificationManager.notify(NOTIFICATION_ID, notificationBuilder.build());
		}
	}

	private synchronized void updateNotificationMerging(String fileName) {
		if (notificationBuilder != null) {
			notificationBuilder.setContentTitle(getString(R.string.merging_file, fileName))
							.setContentText(getString(R.string.download_finalizing))
							.setOngoing(true)
							.setProgress(100, 0, true);
			notificationManager.notify(NOTIFICATION_ID, notificationBuilder.build());
		}
	}

	private synchronized void updateRemainingNotification() {
		if (notificationBuilder == null || activeIds.isEmpty()) return;
		int remaining = activeIds.size();
		String fileName = activeNames.values().stream().findFirst().orElse(getString(R.string.download));
		notificationBuilder.setOngoing(true)
						.setAutoCancel(false)
						.setProgress(0, 0, remaining > 1)
						.setContentTitle(remaining == 1
										? getString(R.string.downloading_file, fileName)
										: getResources().getQuantityString(R.plurals.downloads_running, remaining, remaining))
						.setContentText(remaining == 1
										? getString(R.string.status_queued)
										: getResources().getQuantityString(R.plurals.downloads_running, remaining, remaining));
		notificationManager.notify(NOTIFICATION_ID, notificationBuilder.build());
	}

	private synchronized void onTaskCompleted(@NonNull String taskId, @NonNull String fileName, boolean success) {
		activeIds.remove(taskId);
		activeNames.remove(taskId);
		if (activeIds.isEmpty()) {
			finalizeNotification(fileName, success);
			stopSelf();
		} else {
			updateRemainingNotification();
		}
	}

	private synchronized void onTaskCancelled(@NonNull String taskId) {
		activeIds.remove(taskId);
		activeNames.remove(taskId);
		if (activeIds.isEmpty()) {
			stopForeground(STOP_FOREGROUND_REMOVE);
			notificationManager.cancel(NOTIFICATION_ID);
			notificationBuilder = null;
			stopSelf();
		} else {
			updateRemainingNotification();
		}
	}

	private synchronized void finalizeNotification(String fileName, boolean success) {
		if (notificationBuilder != null) {
			notificationBuilder.setOngoing(false)
							.setAutoCancel(true)
							.setProgress(0, 0, false)
							.setContentTitle(getString(success ? R.string.download_finished : R.string.failed_to_download))
							.setContentText(fileName);
			notificationManager.notify(NOTIFICATION_ID, notificationBuilder.build());

			stopForeground(STOP_FOREGROUND_DETACH);
			notificationBuilder = null;
		}
	}

	private PendingIntent createContentIntent() {
		Intent intent = new Intent(this, MainActivity.class);
		intent.setAction(ACTION_OPEN_DOWNLOADS);
		intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
		return PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
	}

	private void broadcastRecordUpdated(@NonNull String taskId) {
		Intent intent = new Intent(ACTION_DOWNLOAD_RECORD_UPDATED);
		intent.setPackage(getPackageName());
		intent.putExtra(EXTRA_TASK_ID, taskId);
		sendBroadcast(intent);
	}

	public class DownloadBinder extends Binder {
		public DownloadService getService() {
			return DownloadService.this;
		}
	}
}
