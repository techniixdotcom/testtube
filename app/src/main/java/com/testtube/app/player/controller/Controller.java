package com.testtube.app.player.controller;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.pm.ActivityInfo;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateUtils;
import android.view.GestureDetector;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;
import android.widget.ArrayAdapter;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ListAdapter;
import android.widget.ListPopupWindow;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AlertDialog;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleEventObserver;
import androidx.lifecycle.LifecycleOwner;
import androidx.media3.common.Format;
import androidx.media3.common.Player;
import androidx.media3.common.Tracks;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.DecoderCounters;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.CircularProgressIndicator;
import com.testtube.app.AppSettings;
import com.testtube.app.R;
import com.testtube.app.ui.Dialogs;
import com.testtube.app.extractor.StreamCatalog;
import com.testtube.app.nav.TabManager;
import com.testtube.app.player.TestTubePlayerView;
import com.testtube.app.player.common.PlayerLoopMode;
import com.testtube.app.player.common.PlayerPreferences;
import com.testtube.app.player.common.PlayerUtils;
import com.testtube.app.player.controller.gesture.GestureAction;
import com.testtube.app.player.controller.gesture.PlayerGestureListener;
import com.testtube.app.player.controller.gesture.WatchDrag;
import com.testtube.app.player.controller.gesture.ZoomTouchListener;
import com.testtube.app.player.engine.Engine;
import com.testtube.app.player.queue.QueueNav;
import com.testtube.app.util.DeviceUtils;
import com.testtube.app.util.ImageUtils;
import com.testtube.app.util.ViewUtils;

import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.StreamSegment;
import org.schabi.newpipe.extractor.stream.VideoStream;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

enum PlaybackPrimaryAction {
	PLAY(R.drawable.ic_play, R.string.action_play, false, false),
	PAUSE(R.drawable.ic_pause, R.string.action_pause, true, false),
	REPLAY(R.drawable.ic_replay, R.string.action_replay, false, true);

	private final int iconRes;
	private final int contentDescriptionRes;
	private final boolean showsPauseButton;
	private final boolean restartsCurrentItem;

	PlaybackPrimaryAction(int iconRes,
	                      final int contentDescriptionRes,
	                      final boolean showsPauseButton,
	                      final boolean restartsCurrentItem) {
		this.iconRes = iconRes;
		this.contentDescriptionRes = contentDescriptionRes;
		this.showsPauseButton = showsPauseButton;
		this.restartsCurrentItem = restartsCurrentItem;
	}

	@NonNull
	static PlaybackPrimaryAction get(boolean isPlaying,
	                                 final int playbackState,
	                                 @NonNull PlayerLoopMode loopMode,
	                                 final boolean inMiniPlayer,
	                                 final boolean inQueue,
	                                 final boolean hasPlaylistContext) {
		if (isPlaying) return PAUSE;
		if (!inMiniPlayer
						&& playbackState == Player.STATE_ENDED
						&& (loopMode == PlayerLoopMode.PAUSE_AT_END || (!inQueue && !hasPlaylistContext))) {
			return REPLAY;
		}
		return PLAY;
	}

	int iconRes() {
		return iconRes;
	}

	int contentDescriptionRes() {
		return contentDescriptionRes;
	}

	boolean showsPauseButton() {
		return showsPauseButton;
	}

	boolean restartsCurrentItem() {
		return restartsCurrentItem;
	}
}

@UnstableApi
public class Controller {
	private static final long SEEK_STEP_MS = 10_000L;
	private static final long HINT_HIDE_DELAY_MS = 3_000L;
	private static final long UNLOCK_HOLD_MS = 3_000L;
	static final float DISABLED_BUTTON_ALPHA = 0.38f;
	@NonNull
	private final Activity activity;
	@NonNull
	private final TestTubePlayerView playerView;
	@NonNull
	private final Engine engine;
	@NonNull
	private final ZoomTouchListener zoomListener;
	private final PlayerGestureListener gestureListener;
	@NonNull
	private final PlayerPreferences prefs;
	@NonNull
	private final TabManager tabManager;
	@NonNull
	private final Handler handler = new Handler(Looper.getMainLooper());
	private final Runnable hideHintRunnable = this::hideHint;
	@Nullable
	private TextView hintText;
	@NonNull
	private ControllerState state = ControllerState.initial();
	private long lastVideoRenderedCount;
	private long lastFpsUpdateTime;
	private float fps;

	public Controller(@NonNull Activity activity, @NonNull TestTubePlayerView playerView, @NonNull Engine engine, @NonNull PlayerPreferences prefs, @NonNull ZoomTouchListener zoomListener, @NonNull TabManager tabManager) {
		this.activity = activity;
		this.playerView = playerView;
		this.engine = engine;
		this.prefs = prefs;
		this.zoomListener = zoomListener;
		this.tabManager = tabManager;
		this.gestureListener = new PlayerGestureListener(activity, playerView, engine, this);
		this.zoomListener.setOnShowReset(show ->
						showReset(show && isControlsVisible() && state.mode() == ControllerState.Mode.FULLSCREEN_UNLOCK));

		playerView.post(() -> {
			setupHintOverlay();
			setupListeners();
			setupButtonListeners();
			refreshPlaybackButtons();
			refreshQueueNavigationAvailability(engine.getQueueNavigationAvailability());
			playerView.showController();
		});
	}

	public static boolean shouldEnablePrevious(@NonNull QueueNav availability) {
		return availability.isPreviousActionEnabled();
	}

	@NonNull
	private final Runnable hideControls = () -> setControlsVisible(false);
	private final Runnable unlock = this::finishUnlockHold;
	@Nullable
	private ValueAnimator unlockFill;
	private boolean unlockHeld;

	public static boolean shouldEnableNext(@NonNull QueueNav availability) {
		return availability.isNextActionEnabled();
	}

	private static float previousButtonAlpha(@NonNull QueueNav availability) {
		return shouldEnablePrevious(availability) ? 1.0f : DISABLED_BUTTON_ALPHA;
	}

	private static float nextButtonAlpha(@NonNull QueueNav availability) {
		return shouldEnableNext(availability) ? 1.0f : DISABLED_BUTTON_ALPHA;
	}

	static int fsOrientation(boolean portrait) {
		return portrait
						? ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
						: ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
	}

	private static boolean shouldAutoHideControls(boolean isPlaying, boolean isInPictureInPicture) {
		return isPlaying && !isInPictureInPicture;
	}

	public void refreshQueueNavigationAvailability(@NonNull QueueNav availability) {
		playerView.post(() -> {
			applyPreviousButtonState(availability);
			applyNextButtonState(availability);
		});
	}

	private void refreshPlaybackButtons() {
		updateCenterPlaybackButtons(getCenterPrimaryAction());
	}

	@NonNull
	private PlaybackPrimaryAction getCenterPrimaryAction() {
		return PlaybackPrimaryAction.get(
						engine.isPlaying(),
						engine.getPlaybackState(),
						getLoopMode(),
						state.isInMiniPlayer(),
						engine.isCurrentVideoInQueue(),
						tabManager.watchHasPlaylist());
	}

	private void updateCenterPlaybackButtons(@NonNull PlaybackPrimaryAction action) {
		ImageButton play = playerView.findViewById(R.id.btn_play);
		View pause = playerView.findViewById(R.id.btn_pause);
		if (play != null) {
			if (!action.showsPauseButton()) {
				play.setImageResource(action.iconRes());
				play.setContentDescription(activity.getString(action.contentDescriptionRes()));
			}
			play.setVisibility(action.showsPauseButton() ? View.GONE : View.VISIBLE);
		}
		if (pause != null) {
			pause.setVisibility(action.showsPauseButton() ? View.VISIBLE : View.GONE);
		}
	}

	private void setupHintOverlay() {
		this.hintText = playerView.findViewById(R.id.hint_text);
		if (this.hintText != null) {
			int pad = ViewUtils.dpToPx(activity, 8);
			this.hintText.setPadding(pad, pad / 2, pad, pad / 2);
			final FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) this.hintText.getLayoutParams();
			lp.topMargin = ViewUtils.dpToPx(activity, 24);
			this.hintText.setLayoutParams(lp);
		}
	}

	public void setLongPressAction(@Nullable Runnable action) {
		gestureListener.setLongPressAction(action);
	}

	public void setWatchDrag(@Nullable WatchDrag drag) {
		gestureListener.setWatchDrag(drag);
	}

	@SuppressLint("ClickableViewAccessibility")
	private void setupListeners() {
		GestureDetector detector = new GestureDetector(activity, gestureListener);
		playerView.setOnTouchListener((v, ev) -> {
			if (state.isInMiniPlayer()) {
				return false;
			}
			if (state.isLocked()) {
				if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) showLock();
				return true;
			}
			if (gestureListener.isDragging()) {
				gestureListener.onDragTouch(ev);
				if (!gestureListener.isDragging()) {
					MotionEvent cancel = MotionEvent.obtain(ev);
					cancel.setAction(MotionEvent.ACTION_CANCEL);
					detector.onTouchEvent(cancel);
					cancel.recycle();
				}
				return true;
			}
			int action = ev.getAction();
			if (action == MotionEvent.ACTION_DOWN && isControlsVisible()) {
				handler.removeCallbacks(hideControls);
			}
			boolean handled = detector.onTouchEvent(ev);
			if (!handled && isFullscreen()) zoomListener.onTouch(ev);
			if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
				gestureListener.onTouchRelease();
				if (isControlsVisible()) hideControlsAutomatically();
			}
			return handled;
		});

		engine.addListener(new Player.Listener() {
			@Override
			public void onIsPlayingChanged(boolean isPlaying) {
				refreshPlaybackButtons();
				playerView.setKeepScreenOn(isPlaying);
				if (isControlsVisible()) hideControlsAutomatically();
			}

			@Override
			public void onPlaybackStateChanged(int playbackState) {
				refreshPlaybackButtons();
				if (playbackState == Player.STATE_ENDED && getLoopMode() == PlayerLoopMode.PAUSE_AT_END) {
					setControlsVisible(true);
					showHint(activity.getString(R.string.playback_end_pause), HINT_HIDE_DELAY_MS);
				} else if (playbackState == Player.STATE_READY || playbackState == Player.STATE_ENDED) {
					hideControlsAutomatically();
				} else if (playbackState == Player.STATE_BUFFERING && isControlsVisible()) {
					setControlsVisible(true);
				}
				if (playbackState == Player.STATE_READY) refreshQualityLabel();
			}

			@Override
			public void onTracksChanged(@NonNull Tracks tracks) {
				refreshQualityLabel();
			}

			@Override
			public void onPositionDiscontinuity(@NonNull Player.PositionInfo oldPosition, @NonNull Player.PositionInfo newPosition, int reason) {
				if (reason == Player.DISCONTINUITY_REASON_SEEK) {
					handler.removeCallbacks(hideControls);
					setControlsVisible(true);
				}
			}
		});
	}

	private void setupButtonListeners() {
		setupPlaybackButtons();
		setupQualityAndSpeedButtons();
		setupOverlayAndMoreButtons();
	}

	@SuppressLint("ClickableViewAccessibility")
	private void setupPlaybackButtons() {
		setClick(R.id.btn_play, v -> {
			if (getCenterPrimaryAction().restartsCurrentItem()) {
				engine.seekTo(0);
			}
			engine.play();
			setControlsVisible(true);
		});
		setClick(R.id.btn_pause, v -> {
			engine.pause();
			setControlsVisible(true);
		});
		setClick(R.id.btn_prev, v -> {
			engine.skipToPrevious();
			setControlsVisible(true);
		});
		setClick(R.id.btn_next, v -> {
			engine.skipToNext();
			setControlsVisible(true);
		});
		setClick(R.id.btn_seek_back, v -> {
			engine.seekBy(-SEEK_STEP_MS);
			setControlsVisible(true);
		});
		setClick(R.id.btn_seek_forward, v -> {
			engine.seekBy(SEEK_STEP_MS);
			setControlsVisible(true);
		});

		View lockBtn = playerView.findViewById(R.id.btn_lock);
		if (lockBtn != null) {
			lockBtn.setOnTouchListener((v, ev) -> {
				switch (ev.getActionMasked()) {
					case MotionEvent.ACTION_DOWN -> beginUnlockHold();
					case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> cancelUnlockHold();
					default -> {
					}
				}
				return true;
			});
		}

		ImageButton fsBtn = playerView.findViewById(R.id.btn_fullscreen);
		if (fsBtn != null) {
			fsBtn.setOnClickListener(v -> {
				if (!isFullscreen()) {
					enterFullscreen();
				} else {
					exitFullscreen();
				}
			});
		}

		engine.setLoopMode(prefs.getLoopMode());
		setClick(R.id.btn_reset, v -> zoomListener.reset());
	}

	@NonNull
	public PlayerLoopMode getLoopMode() {
		return prefs.getLoopMode();
	}

	public void setLoopMode(@NonNull PlayerLoopMode mode) {
		prefs.setLoopMode(mode);
		engine.setLoopMode(mode);
		refreshPlaybackButtons();
	}

	private int getLoopModeIconRes(@NonNull PlayerLoopMode mode) {
		return switch (mode) {
			case PLAYLIST_NEXT -> R.drawable.ic_playback_end_next;
			case LOOP_ONE -> R.drawable.ic_playback_end_loop;
			case PAUSE_AT_END -> R.drawable.ic_playback_end_pause;
			case PLAYLIST_RANDOM -> R.drawable.ic_playback_end_shuffle;
		};
	}

	private int getLoopModeLabelRes(@NonNull PlayerLoopMode mode) {
		return switch (mode) {
			case PLAYLIST_NEXT -> R.string.playback_end_next;
			case LOOP_ONE -> R.string.playback_end_loop;
			case PAUSE_AT_END -> R.string.playback_end_pause;
			case PLAYLIST_RANDOM -> R.string.playback_end_playlist_random;
		};
	}

	private void setupQualityAndSpeedButtons() {
		TextView qualityView = playerView.findViewById(R.id.btn_quality);

		if (qualityView != null) {
			qualityView.setText(engine.getQualityLabel());
			qualityView.setOnClickListener(v -> {
				List<String> available = engine.getAvailableResolutions();
				if (available.isEmpty()) return;
				String[] labels = available.toArray(new String[0]);
				int checked = Arrays.asList(labels).indexOf(engine.getQuality());
				showSelectionPopup(v, labels, checked, (index, label) -> {
					String selected = labels[index];
					engine.onQualitySelected(selected);
					qualityView.setText(label);
				});
			});
		}
	}

	private void refreshQualityLabel() {
		playerView.post(() -> {
			TextView qualityView = playerView.findViewById(R.id.btn_quality);
			if (qualityView != null) qualityView.setText(engine.getQualityLabel());
		});
	}

	private void showSubtitleOptions() {
		List<String> available = engine.getSubtitles();
		if (available.isEmpty()) {
			showHint(activity.getString(R.string.no_subtitles), HINT_HIDE_DELAY_MS);
			hideControlsAutomatically();
			return;
		}
		String[] options = new String[available.size() + 1];
		options[0] = activity.getString(R.string.subtitles_off);
		for (int i = 0; i < available.size(); i++) options[i + 1] = available.get(i);
		String selected = engine.getSelectedSubtitle();
		int checked = engine.areSubtitlesEnabled() && selected != null ? available.indexOf(selected) + 1 : 0;
		showChoices(R.string.subtitles, R.drawable.ic_subtitles_on, options, checked, (index, label) -> {
			if (index == 0) {
				engine.setSubtitlesEnabled(false);
				showHint(label, HINT_HIDE_DELAY_MS);
			} else {
				engine.setSubtitlesEnabled(true);
				engine.setSubtitleLanguage(label);
				showHint(activity.getString(R.string.subtitles_on) + ": " + label, HINT_HIDE_DELAY_MS);
			}
		});
	}

	private void showEndOptions() {
		PlayerLoopMode[] modes = PlayerLoopMode.values();
		String[] options = new String[modes.length];
		for (int i = 0; i < modes.length; i++) options[i] = activity.getString(getLoopModeLabelRes(modes[i]));
		PlayerLoopMode current = getLoopMode();
		showChoices(getLoopModeLabelRes(current), getLoopModeIconRes(current), options, current.ordinal(),
						(index, label) -> {
							setLoopMode(modes[index]);
							showHint(label, HINT_HIDE_DELAY_MS);
						});
	}

	private void showSegments() {
		List<StreamSegment> segments = engine.getSegments();
		String[] titles = new String[segments.size()];
		int current = -1;
		long positionSeconds = engine.position() / 1000;
		for (int i = 0; i < segments.size(); i++) {
			StreamSegment segment = segments.get(i);
			titles[i] = DateUtils.formatElapsedTime(Math.max(segment.getStartTimeSeconds(), 0)) + " - " + segment.getTitle();
			if (positionSeconds >= segment.getStartTimeSeconds()) current = i;
		}
		showChoices(R.string.segments, R.drawable.ic_segment, titles, current, new SelectionCallback() {
			@Override
			public void onSelected(int index, String label) {
				jumpTo(segments.get(index));
			}

			@Override
			public boolean onLongClick(int index, String label) {
				StreamSegment segment = segments.get(index);
				View preview = activity.getLayoutInflater().inflate(R.layout.dialog_segment, null, false);
				((TextView) preview.findViewById(R.id.segment_title)).setText(segment.getTitle());
				((TextView) preview.findViewById(R.id.segment_time)).setText(
								DateUtils.formatElapsedTime(Math.max(segment.getStartTimeSeconds(), 0)));
				ImageUtils.loadThumb(preview.findViewById(R.id.segment_thumbnail),
								segment.getPreviewUrl() != null ? segment.getPreviewUrl() : engine.getThumbnailUrl());
				Dialogs.builder(activity).setView(preview).setPositiveButton(R.string.jump, (dialog, which) -> {
					jumpTo(segment);
					hideControlsAutomatically();
				}).setNegativeButton(R.string.close, null).show();
				return true;
			}
		});
	}

	private void jumpTo(@NonNull StreamSegment segment) {
		engine.seekTo(segment.getStartTimeSeconds() * 1000L);
		showHint(activity.getString(R.string.jumped_to_segment, segment.getTitle()), HINT_HIDE_DELAY_MS);
	}

	private void showChoices(@StringRes int title, @DrawableRes int icon, @NonNull String[] options, int checked,
	                         @NonNull SelectionCallback callback) {
		AlertDialog dialog = Dialogs.builder(activity)
						.setTitle(title)
						.setAdapter(getAdapter(checked, options, icon), (shown, which) -> {
							callback.onSelected(which, options[which]);
							hideControlsAutomatically();
						})
						.setNegativeButton(R.string.cancel, null)
						.create();
		dialog.getListView().setOnItemLongClickListener((parent, view, position, id) -> {
			if (!callback.onLongClick(position, options[position])) return false;
			dialog.dismiss();
			return true;
		});
		dialog.show();
	}

	private void setupOverlayAndMoreButtons() {
		setClick(R.id.btn_more, v -> {
			setControlsVisible(true);
			if (activity.isInPictureInPictureMode()) return;
			BottomSheetDialog bottomSheetDialog = new BottomSheetDialog(activity);
			View bottomSheetView = activity.getLayoutInflater().inflate(
							R.layout.bottom_sheet_more_options,
							new FrameLayout(activity),
							false);
			bottomSheetDialog.setContentView(bottomSheetView);

			FrameLayout bottomSheet = bottomSheetDialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
			if (bottomSheet != null) {
				BottomSheetBehavior<FrameLayout> behavior = BottomSheetBehavior.from(bottomSheet);
				bottomSheetView.measure(View.MeasureSpec.makeMeasureSpec(ViewUtils.getScreenWidth(activity), View.MeasureSpec.AT_MOST), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
				behavior.setPeekHeight(bottomSheetView.getMeasuredHeight());
			}

			if (activity instanceof LifecycleOwner lifecycleOwner) {
				LifecycleEventObserver observer = (source, event) -> {
					if (event == Lifecycle.Event.ON_PAUSE && activity.isInPictureInPictureMode())
						bottomSheetDialog.dismiss();
				};
				lifecycleOwner.getLifecycle().addObserver(observer);
				bottomSheetDialog.setOnDismissListener(dialog -> {
					lifecycleOwner.getLifecycle().removeObserver(observer);
					hideControlsAutomatically();
				});
			} else {
				bottomSheetDialog.setOnDismissListener(dialog -> hideControlsAutomatically());
			}

			List<String> subtitles = engine.getSubtitles();
			View subtitleRow = bottomSheetView.findViewById(R.id.option_subtitles);
			subtitleRow.setAlpha(subtitles.isEmpty() ? 0.5f : 1.0f);
			((ImageView) bottomSheetView.findViewById(R.id.option_subtitles_icon)).setImageResource(
							engine.areSubtitlesEnabled() ? R.drawable.ic_subtitles_on : R.drawable.ic_subtitles_off);
			PlayerLoopMode endMode = getLoopMode();
			((ImageView) bottomSheetView.findViewById(R.id.option_end_icon)).setImageResource(getLoopModeIconRes(endMode));
			((TextView) bottomSheetView.findViewById(R.id.option_end_label)).setText(getLoopModeLabelRes(endMode));
			bottomSheetView.findViewById(R.id.option_segments)
							.setVisibility(engine.getSegments().isEmpty() ? View.GONE : View.VISIBLE);
			bottomSheetView.findViewById(R.id.option_lock)
							.setVisibility(state.isFullscreen() && !state.isLocked() ? View.VISIBLE : View.GONE);
			setupBottomSheetOption(bottomSheetView, R.id.option_subtitles, b -> {
				bottomSheetDialog.dismiss();
				showSubtitleOptions();
			});
			setupBottomSheetOption(bottomSheetView, R.id.option_end, b -> {
				bottomSheetDialog.dismiss();
				showEndOptions();
			});
			setupBottomSheetOption(bottomSheetView, R.id.option_segments, b -> {
				bottomSheetDialog.dismiss();
				showSegments();
			});
			setupBottomSheetOption(bottomSheetView, R.id.option_lock, b -> {
				bottomSheetDialog.dismiss();
				toggleLockState();
				showHint(activity.getString(R.string.lock_hold_hint), HINT_HIDE_DELAY_MS);
			});
			setupBottomSheetOption(bottomSheetView, R.id.option_audio_track, b -> {
				showAudioTrackOptions();
				bottomSheetDialog.dismiss();
			});
			setupBottomSheetOption(bottomSheetView, R.id.option_pip, b -> {
				playerView.enterPiP();
				bottomSheetDialog.dismiss();
			});
			setupBottomSheetOption(bottomSheetView, R.id.option_stream_details, b -> {
				showVideoDetails();
				bottomSheetDialog.dismiss();
			});
			bottomSheetDialog.show();
		});
	}

	private void showAudioTrackOptions() {
		List<AudioStream> audioTracks = engine.getAvailableAudioTracks();
		if (audioTracks.isEmpty()) return;
		String[] options = new String[audioTracks.size()];
		for (int i = 0; i < audioTracks.size(); i++) {
			AudioStream s = audioTracks.get(i);
			int bitrate = s.getAverageBitrate() > 0 ? s.getAverageBitrate() : s.getBitrate();
			options[i] = s.getAudioTrackName() == null ? bitrate + "kbps" : String.format("%s (%s)", s.getAudioTrackName(), bitrate + "kbps");
		}
		int checked = -1;
		AudioStream selected = engine.getAudioTrack();
		if (selected != null) {
			for (int i = 0; i < audioTracks.size(); i++) {
				if (audioTracks.get(i).getContent().equals(selected.getContent())) checked = i;
			}
		}
		showChoices(R.string.audio_track, R.drawable.ic_track, options, checked, (index, label) -> {
			engine.setAudioTrack(audioTracks.get(index));
			showHint(label, HINT_HIDE_DELAY_MS);
		});
	}

	@NonNull
	private ListAdapter getAdapter(int checkedItem, String[] options, @DrawableRes int iconRes) {
		return new ArrayAdapter<>(activity, R.layout.dialog_resize_mode_item, options) {
			@NonNull
			@Override
			public View getView(int position, @Nullable View convertView, @NonNull ViewGroup parent) {
				View view = (convertView == null) ? activity.getLayoutInflater().inflate(R.layout.dialog_resize_mode_item, parent, false) : convertView;
				ImageView icon = view.findViewById(R.id.icon);
				TextView text = view.findViewById(R.id.text);
				icon.setImageResource(iconRes);
				text.setText(getItem(position));
				boolean checked = position == checkedItem;
				int color = ViewUtils.themeColor(activity, checked
								? androidx.appcompat.R.attr.colorPrimary
								: com.google.android.material.R.attr.colorOnSurfaceVariant);
				icon.setColorFilter(color);
				text.setTextColor(color);
				text.setTypeface(ViewUtils.appTypeface(activity, checked ? Typeface.BOLD : Typeface.NORMAL));
				return view;
			}
		};
	}

	private void showVideoDetails() {
		StreamCatalog details = engine.getStreamCatalog();
		if (details == null) {
			showHint(activity.getString(R.string.unable_to_get_stream_info), HINT_HIDE_DELAY_MS);
			hideControlsAutomatically();
			return;
		}
		lastVideoRenderedCount = 0;
		lastFpsUpdateTime = 0;
		fps = 0;
		MaterialAlertDialogBuilder builder = Dialogs.builder(activity);
		builder.setTitle(R.string.info).setPositiveButton(R.string.confirm, null);
		String[] info = {getVideoDetailsText(details)};
		builder.setMessage(info[0]).setNeutralButton(R.string.copy, (dialog, which) -> {
			DeviceUtils.copyToClipboard(activity, activity.getString(R.string.info), info[0]);
			showHint(activity.getString(R.string.debug_info_copied), HINT_HIDE_DELAY_MS);
		});
		AlertDialog dialog = builder.show();
		hideControlsAutomatically();
		Handler updateHandler = new Handler(Looper.getMainLooper());
		updateHandler.post(new Runnable() {
			@Override
			public void run() {
				if (dialog.isShowing()) {
					info[0] = getVideoDetailsText(details);
					dialog.setMessage(info[0]);
					updateHandler.postDelayed(this, 1000);
				}
			}
		});
	}

	@NonNull
	private String getVideoDetailsText(@NonNull StreamCatalog details) {
		StringBuilder sb = new StringBuilder();
		Format vF = engine.getVideoFormat();
		Format aF = engine.getAudioFormat();
		DecoderCounters counters = engine.getVideoDecoderCounters();
		if (counters != null) {
			long now = System.currentTimeMillis();
			if (lastFpsUpdateTime > 0) {
				long diff = now - lastFpsUpdateTime;
				if (diff >= 1000) {
					fps = Math.max(0, counters.renderedOutputBufferCount - lastVideoRenderedCount) * 1000f / diff;
					lastVideoRenderedCount = counters.renderedOutputBufferCount;
					lastFpsUpdateTime = now;
				}
			} else {
				lastVideoRenderedCount = counters.renderedOutputBufferCount;
				lastFpsUpdateTime = now;
			}
			sb.append(activity.getString(R.string.fps)).append(": ").append(String.format(Locale.getDefault(), "%.2f", fps)).append("\n");
			sb.append(activity.getString(R.string.dropped_frames)).append(": ").append(counters.droppedBufferCount).append("\n");
		}
		if (vF != null)
			sb.append(activity.getString(R.string.video_format)).append(": ").append(vF.sampleMimeType).append("\n").append(activity.getString(R.string.resolution)).append(": ").append(vF.width).append("x").append(vF.height).append("\n").append(activity.getString(R.string.bitrate)).append(": ").append(vF.bitrate / 1000).append(" kbps\n");
		if (aF != null) {
			sb.append(activity.getString(R.string.audio_format)).append(": ").append(aF.sampleMimeType).append("\n");
			if (aF.bitrate > 0)
				sb.append(activity.getString(R.string.bitrate)).append(": ").append(aF.bitrate / 1000).append(" kbps\n");
			if (aF.channelCount > 0)
				sb.append(activity.getString(R.string.channels)).append(": ").append(aF.channelCount).append("\n");
			if (aF.sampleRate > 0)
				sb.append(activity.getString(R.string.sample_rate)).append(": ").append(aF.sampleRate).append(" Hz\n");
		}
		String q = engine.getQuality();
		VideoStream playing = engine.getVideoStream();
		for (VideoStream vs : playing != null ? List.of(playing) : details.getVideoStreams())
			if (vs.getResolution().equals(q)) {
				sb.append(activity.getString(R.string.active_stream_video, 1, activity.getString(R.string.active_label), vs.getResolution(), vs.getFormat() != null ? vs.getFormat().name() : activity.getString(R.string.unknown), vs.getCodec())).append("\n");
				break;
			}
		int aIdx = engine.getSelectedAudioTrackIndex();
		if (aIdx >= 0) {
			AudioStream a = engine.getAvailableAudioTracks().get(aIdx);
			sb.append(activity.getString(R.string.active_stream_audio, a.getFormat() != null ? a.getFormat().name() : activity.getString(R.string.unknown), a.getCodec(), a.getAverageBitrate() > 0 ? a.getAverageBitrate() + "kbps" : activity.getString(R.string.unknown_bitrate)));
		}
		return sb.toString();
	}

	private void setupBottomSheetOption(@NonNull View root, int id, @NonNull View.OnClickListener l) {
		View o = root.findViewById(id);
		if (o != null) o.setOnClickListener(l);
	}

	public void enterFullscreen() {
		if (state.isFullscreen()) return;
		final ControllerState.Mode previousState = state.mode();
		state = state.enterFullscreen();
		applyControllerState(previousState, true);
	}

	public void exitFullscreen() {
		if (!state.isFullscreen()) return;
		final ControllerState.Mode previousState = state.mode();
		state = state.exitFullscreen();
		applyControllerState(previousState, true);
		zoomListener.reset();
		if (AppSettings.gestureLeft() != GestureAction.Vertical.BRIGHTNESS
						&& AppSettings.gestureRight() != GestureAction.Vertical.BRIGHTNESS) {
			gestureListener.resetBrightness();
		}
	}

	public void onPictureInPictureModeChanged(boolean isInPiP) {
		final ControllerState.Mode previousState = state.mode();
		state = isInPiP ? state.enterPip() : state.exitPip();
		applyControllerState(previousState, !isInPiP);
	}

	public void resetBrightness() {
		gestureListener.resetBrightness();
	}

	public void enterMiniPlayer() {
		gestureListener.resetBrightness();
		final ControllerState.Mode previousState = state.mode();
		state = state.enterMiniPlayer();
		applyControllerState(previousState, true);
	}

	public void exitMiniPlayer() {
		final ControllerState.Mode previousState = state.mode();
		state = state.exitMiniPlayer();
		applyControllerState(previousState, true);
	}

	private void applyRenderState(@NonNull ControllerState.RenderState renderState) {
		View center = playerView.findViewById(R.id.center_controls);
		View other = playerView.findViewById(R.id.other_controls);
		View bar = playerView.findViewById(R.id.exo_progress);
		View lock = playerView.findViewById(R.id.lock_container);
		if (!renderState.lockVisible()) resetUnlockHold();
		if (center != null) {
			ViewUtils.animateViewAlpha(center, renderState.centerVisible() ? 1.0f : 0.0f, View.GONE);
		}
		if (other != null) {
			ViewUtils.animateViewAlpha(other, renderState.otherVisible() ? 1.0f : 0.0f, View.GONE);
		}
		if (bar != null) {
			ViewUtils.animateViewAlpha(bar, renderState.progressVisible() ? 1.0f : 0.0f, View.GONE);
		}
		showReset(renderState.resetVisible());
		if (lock != null) {
			ViewUtils.animateViewAlpha(lock, renderState.lockVisible() ? 1.0f : 0.0f, View.GONE);
		}
	}

	private void showReset(boolean show) {
		View btn = playerView.findViewById(R.id.btn_reset);
		if (btn != null) btn.setVisibility(show ? View.VISIBLE : View.GONE);
	}

	private void hideControlsAutomatically() {
		handler.removeCallbacks(hideControls);
		if (unlockHeld) return;
		if (shouldAutoHideControls(engine.isPlaying(), state.isInPictureInPicture())) {
			handler.postDelayed(hideControls, 3000);
		}
	}

	public void showHint(@NonNull String text, long durationMs) {
		if (hintText == null || activity.isInPictureInPictureMode() || state.isInPictureInPicture() || state.isInMiniPlayer())
			return;
		hintText.setText(text);
		ViewUtils.animateViewAlpha(hintText, 1.0f, View.GONE);
		handler.removeCallbacks(hideHintRunnable);
		if (durationMs > 0) handler.postDelayed(hideHintRunnable, durationMs);
	}

	public boolean isFullscreen() {
		return state.isFullscreen();
	}

	public boolean isControlsVisible() {
		return state.controlsVisible();
	}

	public void setControlsVisible(boolean visible) {
		state = state.withControlsVisible(visible);
		handler.removeCallbacks(hideControls);
		final ControllerState.RenderState renderState = state.renderState(
						engine.getPlaybackState() == Player.STATE_BUFFERING,
						zoomListener.isZoomed());
		applyRenderState(renderState);
		if (renderState.controlsVisible()) {
			hideControlsAutomatically();
		}
	}

	private void toggleLockState() {
		final ControllerState.Mode previousState = state.mode();
		state = state.toggleLock();
		applyControllerState(previousState, true);
	}

	private void applyControllerState(@NonNull ControllerState.Mode previousState,
	                                  final boolean controlsVisible) {
		playerView.applyControllerState(
						previousState,
						state.mode(),
						fsOrientation(PlayerUtils.isPortrait(engine)));
		if (state.isInPictureInPicture() || state.isInMiniPlayer()) {
			hideHint();
		}
		refreshPlaybackButtons();
		setControlsVisible(controlsVisible);
	}

	public boolean isLocked() {
		return state.isLocked();
	}

	public void showLock() {
		if (!state.isLocked()) return;
		setControlsVisible(true);
		showHint(activity.getString(R.string.lock_hold_hint), HINT_HIDE_DELAY_MS);
	}

	private void beginUnlockHold() {
		if (!state.isLocked()) return;
		resetUnlockHold();
		unlockHeld = true;
		handler.removeCallbacks(hideControls);
		showHint(activity.getString(R.string.lock_hold_hint), 0);
		CircularProgressIndicator ring = playerView.findViewById(R.id.lock_progress);
		if (ring != null) {
			ValueAnimator fill = ValueAnimator.ofInt(0, ring.getMax());
			fill.setDuration(UNLOCK_HOLD_MS);
			fill.setInterpolator(new LinearInterpolator());
			fill.addUpdateListener(step -> ring.setProgressCompat((int) step.getAnimatedValue(), false));
			fill.start();
			unlockFill = fill;
		}
		handler.postDelayed(unlock, UNLOCK_HOLD_MS);
	}

	private void cancelUnlockHold() {
		if (!state.isLocked()) return;
		resetUnlockHold();
		showHint(activity.getString(R.string.lock_hold_hint), HINT_HIDE_DELAY_MS);
		hideControlsAutomatically();
	}

	private void resetUnlockHold() {
		unlockHeld = false;
		handler.removeCallbacks(unlock);
		if (unlockFill != null) {
			unlockFill.cancel();
			unlockFill = null;
		}
		CircularProgressIndicator ring = playerView.findViewById(R.id.lock_progress);
		if (ring != null) ring.setProgressCompat(0, false);
	}

	private void finishUnlockHold() {
		if (!state.isLocked()) return;
		resetUnlockHold();
		playerView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
		toggleLockState();
		showHint(activity.getString(R.string.screen_unlocked), HINT_HIDE_DELAY_MS);
	}

	public void hideHint() {
		if (hintText != null) ViewUtils.animateViewAlpha(hintText, 0.0f, View.GONE);
	}

	private void showSelectionPopup(@NonNull View anchor, @NonNull String[] options, int checkedIndex, @NonNull SelectionCallback callback) {
		setControlsVisible(true);
		ListPopupWindow popup = new ListPopupWindow(activity);
		popup.setAnchorView(anchor);
		popup.setModal(true);
		ArrayAdapter<String> adapter = createSelectionAdapter(checkedIndex, options);
		popup.setAdapter(adapter);
		popup.setWidth(calculatePopupWidth(adapter, options.length));
		popup.setOnItemClickListener((p, v, pos, id) -> {
			callback.onSelected(pos, options[pos]);
			popup.dismiss();
			hideControlsAutomatically();
		});
		popup.show();
		ListView lv = popup.getListView();
		if (lv != null) lv.setOnItemLongClickListener((p, v, pos, id) -> {
			if (!callback.onLongClick(pos, options[pos])) return false;
			popup.dismiss();
			return true;
		});
	}

	private ArrayAdapter<String> createSelectionAdapter(int checked, @NonNull String[] options) {
		return new ArrayAdapter<>(activity, R.layout.item_menu_list, options) {
			@NonNull
			@Override
			public View getView(int pos, @Nullable View conv, @NonNull ViewGroup parent) {
				TextView tv = (TextView) super.getView(pos, conv, parent);
				boolean selected = pos == checked;
				tv.setTextColor(ViewUtils.themeColor(activity, selected
								? androidx.appcompat.R.attr.colorPrimary
								: com.google.android.material.R.attr.colorOnSurfaceVariant));
				tv.setTypeface(ViewUtils.appTypeface(activity, selected ? Typeface.BOLD : Typeface.NORMAL));
				return tv;
			}
		};
	}

	private int calculatePopupWidth(@NonNull ListAdapter adapter, int itemCount) {
		int maxWidth = 0;
		for (int i = 0; i < itemCount; i++) {
			View view = adapter.getView(i, null, new ListView(activity));
			view.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
			maxWidth = Math.max(maxWidth, view.getMeasuredWidth());
		}
		return Math.min(maxWidth, (int) (ViewUtils.getScreenWidth(activity) * 0.8));
	}

	private void setClick(int id, @NonNull View.OnClickListener listener) {
		View view = playerView.findViewById(id);
		if (view != null) view.setOnClickListener(listener);
	}

	private void applyPreviousButtonState(@NonNull QueueNav availability) {
		View button = playerView.findViewById(R.id.btn_prev);
		if (button == null) return;
		button.setEnabled(shouldEnablePrevious(availability));
		button.setAlpha(previousButtonAlpha(availability));
	}

	private void applyNextButtonState(@NonNull QueueNav availability) {
		View button = playerView.findViewById(R.id.btn_next);
		if (button == null) return;
		button.setEnabled(shouldEnableNext(availability));
		button.setAlpha(nextButtonAlpha(availability));
	}

	private interface SelectionCallback {
		void onSelected(int index, String label);

		default boolean onLongClick(int index, String label) {
			return false;
		}
	}
}
