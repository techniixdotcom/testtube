package com.testtube.app.ui;

import android.app.Activity;
import android.content.Context;
import android.content.DialogInterface;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.text.format.Formatter;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.LayoutRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.widget.NestedScrollView;

import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.slider.Slider;
import com.testtube.app.AppGraph;
import com.testtube.app.AppSettings;
import com.testtube.app.R;
import com.testtube.app.filter.AiChannelList;
import com.testtube.app.filter.ContentFilters;
import com.testtube.app.links.LinkDefaults;
import com.testtube.app.player.common.PlayerPreferences;
import com.testtube.app.player.controller.gesture.GestureAction;
import com.testtube.app.update.UpdateManager;
import com.testtube.app.util.StringUtils;
import com.testtube.app.util.ToastUtils;
import com.testtube.app.util.ViewUtils;

import java.util.function.ToIntFunction;

/**
 * Welcome dialog on first start and the settings behind the logo. Same choices grouped by topic,
 * saved on close.
 */
final class SettingsDialog {
	private static final float DISABLED_ALPHA = 0.38f;

	private SettingsDialog() {
	}

	/**
	 * @param onShortsChanged Shorts toggled, lists should reload
	 * @param onSaved         after saving
	 */
	static void showWelcome(@NonNull Activity activity,
	                        @NonNull UpdateManager updates,
	                        @NonNull AiChannelList aiChannels,
	                        @NonNull PlayerPreferences prefs,
	                        @NonNull ContentFilters filters,
	                        @NonNull Runnable onShortsChanged,
	                        @NonNull Runnable onSaved) {
		show(activity, updates, aiChannels, prefs, filters, true, onShortsChanged, onSaved);
	}

	static void showSettings(@NonNull Activity activity,
	                         @NonNull UpdateManager updates,
	                         @NonNull AiChannelList aiChannels,
	                         @NonNull PlayerPreferences prefs,
	                         @NonNull ContentFilters filters,
	                         @NonNull Runnable onShortsChanged,
	                         @NonNull Runnable onSaved) {
		show(activity, updates, aiChannels, prefs, filters, false, onShortsChanged, onSaved);
	}

	/** "All", or how many links open here ("2 of 4"). */
	@NonNull
	private static String openLinksValue(@NonNull Activity activity) {
		LinkDefaults.Status status = LinkDefaults.status(activity);
		if (status == null) return "";
		return status.allApproved() ? activity.getString(R.string.setting_open_links_all)
						: activity.getString(R.string.setting_open_links_count, status.approved(), status.total());
	}

	private static void show(@NonNull Activity activity,
	                         @NonNull UpdateManager updates,
	                         @NonNull AiChannelList aiChannels,
	                         @NonNull PlayerPreferences prefs,
	                         @NonNull ContentFilters filters,
	                         boolean welcome,
	                         @NonNull Runnable onShortsChanged,
	                         @NonNull Runnable onSaved) {
		LayoutInflater inflater = activity.getLayoutInflater();
		View view = inflater.inflate(R.layout.dialog_settings, null, false);
		Form form = new Form(activity, inflater, view.findViewById(R.id.settings_content));

		ViewGroup appearance = form.section(R.string.settings_section_appearance);
		AppSettings.Theme[] themeValues = AppSettings.Theme.values();
		int[] themeLabels = new int[themeValues.length];
		for (int i = 0; i < themeValues.length; i++) themeLabels[i] = themeValues[i].label;
		ChoiceRow<AppSettings.Theme> theme = new ChoiceRow<>(form, appearance, R.string.setting_theme, 0,
						themeValues, themeLabels, AppSettings.theme());

		ViewGroup feeds = form.section(R.string.settings_section_content);
		MaterialSwitch searchOnlyHome = form.toggle(feeds, R.string.setting_search_only_home,
						R.string.setting_search_only_home_summary, AppSettings.searchOnlyHome());
		MaterialSwitch shorts = form.toggle(feeds, R.string.setting_shorts, R.string.setting_shorts_summary,
						AppSettings.showShorts());
		MaterialSwitch subscriptions = form.toggle(feeds, R.string.setting_subscriptions,
						R.string.setting_subscriptions_summary, AppSettings.showSubscriptions());
		MaterialSwitch channelPages = form.toggle(feeds, R.string.setting_channel_pages,
						R.string.setting_channel_pages_summary, AppSettings.fullChannelPages());
		MaterialSwitch aiFilter = form.toggle(feeds, R.string.setting_ai_filter, R.string.setting_ai_filter_summary,
						aiChannels.isEnabled());
		if (!welcome) {
			View aiAllowed = form.value(feeds, R.string.setting_ai_allowed, R.string.setting_ai_allowed_summary,
							String.valueOf(filters.aiAllowedChannels().size()));
			TextView aiAllowedCount = aiAllowed.findViewById(R.id.setting_value);
			// applies right away; lists catch up when settings close
			aiAllowed.setOnClickListener(v -> AiExceptionsDialog.show(activity, filters,
							() -> aiAllowedCount.setText(String.valueOf(filters.aiAllowedChannels().size()))));
		}

		// 12+: whether other apps' links open here (system setting)
		if (!welcome && LinkDefaults.supported()) {
			View openLinks = form.value(feeds, R.string.setting_open_links, R.string.setting_open_links_summary,
							openLinksValue(activity));
			TextView openLinksValue = openLinks.findViewById(R.id.setting_value);
			openLinks.setOnClickListener(v -> LinkDefaults.openSettings(activity));
			// back from Android's screen, show what was picked
			openLinks.getViewTreeObserver().addOnWindowFocusChangeListener(hasFocus -> {
				if (hasFocus) openLinksValue.setText(openLinksValue(activity));
			});
		}

		ViewGroup watched = form.section(R.string.settings_section_watched);
		MaterialSwitch greyWatched = form.toggle(watched, R.string.setting_grey_watched,
						R.string.setting_grey_watched_summary, AppSettings.greyOutWatched());
		Slider dim = form.percentSlider(watched, R.string.setting_watched_dim_title, 0,
						R.string.setting_watched_dim_description, 20, 90, AppSettings.watchedDimPercent());
		Slider threshold = form.percentSlider(watched, R.string.setting_watched_threshold_title,
						R.string.setting_watched_threshold_summary, R.string.setting_watched_threshold_description,
						50, 100, filters.watchedThreshold());
		// darkness only matters while greying is on
		View dimRow = (View) dim.getParent();
		enable(dimRow, dim, greyWatched.isChecked());
		greyWatched.setOnCheckedChangeListener((button, checked) -> enable(dimRow, dim, checked));

		ViewGroup playback = form.section(R.string.settings_section_playback);
		QualityRow wifi = new QualityRow(form, playback, R.string.setting_quality_wifi, 0, prefs.getQuality(false));
		QualityRow mobile = new QualityRow(form, playback, R.string.setting_quality_mobile,
						R.string.setting_quality_summary, prefs.getQuality(true));
		ChoiceRow<Boolean> minimizeTo = new ChoiceRow<>(form, playback, R.string.setting_minimize_to,
						R.string.setting_minimize_summary, new Boolean[]{false, true},
						new int[]{R.string.minimize_bottom_bar, R.string.minimize_floating}, AppSettings.floatingPlayer());

		AppSettings.CacheSize[] cacheValues = AppSettings.CacheSize.values();
		int[] cacheLabels = new int[cacheValues.length];
		int[] cacheShortLabels = new int[cacheValues.length];
		for (int i = 0; i < cacheValues.length; i++) {
			cacheLabels[i] = cacheValues[i].label;
			cacheShortLabels[i] = cacheValues[i].shortLabel;
		}
		ChoiceRow<AppSettings.CacheSize> cacheLimit = new ChoiceRow<>(form, playback, R.string.setting_cache_size,
						R.string.setting_cache_size_summary, cacheValues, cacheLabels, cacheShortLabels,
						AppSettings.cacheSize());

		View clearCache = form.value(playback, R.string.setting_clear_cache, R.string.setting_clear_cache_summary,
						PENDING_SIZE);
		TextView cacheSize = clearCache.findViewById(R.id.setting_value);
		// last measured, main thread only; null while measuring
		AppGraph.CacheUsage[] usage = new AppGraph.CacheUsage[1];
		showCacheSize(activity, cacheSize, usage, false);
		clearCache.setOnClickListener(v -> Dialogs.builder(activity)
						.setTitle(R.string.setting_clear_cache)
						.setMessage(clearMessage(activity, cacheSize.getText(), usage[0]))
						.setNegativeButton(R.string.cancel, null)
						.setPositiveButton(R.string.clear, (dialog, which) -> {
							clearHistory(activity, filters);
							showCacheSize(activity, cacheSize, usage, true);
						})
						.show());
		MaterialSwitch clearOnExit = form.toggle(playback, R.string.setting_clear_cache_on_exit,
						R.string.setting_clear_cache_on_exit_summary, AppSettings.clearCacheOnExit());
		MaterialSwitch allowHdr = form.toggle(playback, R.string.setting_allow_hdr,
						R.string.setting_allow_hdr_summary, AppSettings.allowHdr());
		MaterialSwitch preferAvc = form.toggle(playback, R.string.setting_prefer_avc,
						R.string.setting_prefer_avc_summary, AppSettings.preferAvc());

		ViewGroup gestures = form.section(R.string.settings_section_gestures);
		MaterialSwitch customGestures = form.toggle(gestures, R.string.setting_gestures,
						R.string.setting_gestures_summary, AppSettings.gesturesEnabled());
		ChoiceRow<GestureAction.Vertical> left = verticalRow(form, gestures, R.string.setting_gesture_left,
						AppSettings.savedGestureLeft());
		ChoiceRow<GestureAction.Vertical> right = verticalRow(form, gestures, R.string.setting_gesture_right,
						AppSettings.savedGestureRight());
		GestureAction.Horizontal[] horizontalValues = GestureAction.Horizontal.values();
		ChoiceRow<GestureAction.Horizontal> horizontal = new ChoiceRow<>(form, gestures,
						R.string.setting_gesture_horizontal, 0, horizontalValues,
						labels(horizontalValues, value -> value.label),
						AppSettings.savedGestureHorizontal());
		GestureAction.DoubleTap[] doubleTapValues = GestureAction.DoubleTap.values();
		ChoiceRow<GestureAction.DoubleTap> doubleTap = new ChoiceRow<>(form, gestures,
						R.string.setting_gesture_double_tap, 0, doubleTapValues,
						labels(doubleTapValues, value -> value.label),
						AppSettings.savedGestureDoubleTap());
		// only apply with custom gestures on
		ChoiceRow<?>[] gestureRows = {left, right, horizontal, doubleTap};
		for (ChoiceRow<?> row : gestureRows) row.setEnabled(customGestures.isChecked());
		customGestures.setOnCheckedChangeListener((button, checked) -> {
			for (ChoiceRow<?> row : gestureRows) row.setEnabled(checked);
		});

		ViewGroup comments = form.section(R.string.settings_section_comments);
		MaterialSwitch commenting = form.toggle(comments, R.string.setting_commenting,
						R.string.setting_commenting_summary, AppSettings.commentingEnabled());

		// F-Droid's builds get their updates from F-Droid
		ViewGroup app = UpdateManager.available() ? form.section(R.string.settings_section_updates) : null;
		MaterialSwitch autoUpdate = app == null ? null : form.toggle(app, R.string.update_auto,
						R.string.update_auto_summary, updates.autoCheckEnabled());
		MaterialSwitch prereleases = app == null ? null : form.toggle(app, R.string.setting_prereleases,
						R.string.setting_prereleases_summary, updates.prereleasesEnabled());
		if (app != null) {
			// saved now so "Check for updates" below already uses it
			prereleases.setOnCheckedChangeListener((button, checked) -> updates.setPrereleases(checked));
			if (!welcome) {
				form.value(app, R.string.update_check_now, 0, "").setOnClickListener(v -> updates.check(activity, true));
			}
		}

		View header = inflater.inflate(R.layout.dialog_settings_header, null, false);
		((TextView) header.findViewById(R.id.settings_title)).setText(welcome ? R.string.welcome_title : R.string.settings_title);
		((TextView) header.findViewById(R.id.settings_subtitle)).setText(welcome
						? activity.getString(R.string.welcome_message)
						: activity.getString(R.string.app_name) + " " + versionName(activity));

		AlertDialog settingsDialog = Dialogs.builder(activity, R.style.ThemeOverlay_TestTube_AlertDialog_Page)
						.setCustomTitle(header)
						.setView(view)
						.setPositiveButton(welcome ? R.string.welcome_start : R.string.update_close, null)
						.setOnDismissListener(dialog -> {
							boolean shortsChanged = shorts.isChecked() != AppSettings.showShorts();
							AppSettings.setShowShorts(shorts.isChecked());
							AppSettings.setShowSubscriptions(subscriptions.isChecked());
							AppSettings.setSearchOnlyHome(searchOnlyHome.isChecked());
							// downloads the list when turned on; lists refresh once it's in
							aiChannels.setEnabled(aiFilter.isChecked());
							AppSettings.setFullChannelPages(channelPages.isChecked());
							AppSettings.setGreyOutWatched(greyWatched.isChecked());
							AppSettings.setWatchedDimPercent(Math.round(dim.getValue()));
							filters.setWatchedThreshold(Math.round(threshold.getValue()));
							prefs.setQuality(false, wifi.quality);
							prefs.setQuality(true, mobile.quality);
							AppSettings.setFloatingPlayer(minimizeTo.value);
							if (cacheLimit.value != AppSettings.cacheSize()) {
								AppSettings.setCacheSize(cacheLimit.value);
								AppGraph.of(activity).applyCacheSize();
							}
							AppSettings.setClearCacheOnExit(clearOnExit.isChecked());
							// applies from the next video (the current one keeps its streams)
							AppSettings.setAllowHdr(allowHdr.isChecked());
							AppSettings.setPreferAvc(preferAvc.isChecked());
							AppSettings.setGesturesEnabled(customGestures.isChecked());
							AppSettings.setGestures(left.value, right.value, horizontal.value, doubleTap.value);
							AppSettings.setCommentingEnabled(commenting.isChecked());
							if (autoUpdate != null) updates.setAutoCheck(autoUpdate.isChecked());
							if (prereleases != null) updates.setPrereleases(prereleases.isChecked());
							if (shortsChanged) onShortsChanged.run();
							AppSettings.Theme previousTheme = AppSettings.theme();
							AppSettings.setTheme(theme.value);
							onSaved.run();
							if (theme.value != previousTheme) applyTheme(activity, theme.value);
						})
						.show();
		showMoreArrow(settingsDialog, view.findViewById(R.id.settings_scroll));
	}

	/** Switches colours now. The screen rebuilds and an open video reopens where it was. */
	private static void applyTheme(@NonNull Activity activity, @NonNull AppSettings.Theme theme) {
		boolean wasNight = isNight(activity.getResources().getConfiguration());
		AppCompatDelegate.setDefaultNightMode(theme.nightMode);
		boolean night = theme.nightMode == AppCompatDelegate.MODE_NIGHT_YES
						|| theme == AppSettings.Theme.SYSTEM && isNight(Resources.getSystem().getConfiguration());
		// same colours either way (System on a dark phone and NiiX Dark): nothing to rebuild
		if (night == wasNight) return;
		// once the dialog is fully gone, not inside its dismiss
		activity.getWindow().getDecorView().post(() -> {
			if (activity.isFinishing() || activity.isDestroyed()) return;
			if (activity instanceof MainActivity main) {
				main.recreateForTheme();
			} else {
				activity.recreate();
			}
		});
	}

	/**
	 * Down arrow on the button row, level with Close, while there are more settings below. Tapping
	 * scrolls most of a screen. On the button row so it never covers a setting; people kept missing
	 * everything below the fold, damn it.
	 */
	private static void showMoreArrow(@NonNull AlertDialog dialog, @NonNull NestedScrollView scroll) {
		FrameLayout content = dialog.findViewById(android.R.id.content);
		Button close = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
		if (content == null || close == null) return;
		Context context = content.getContext();
		int size = ViewUtils.dpToPx(context, MORE_ARROW_DP);
		int padding = ViewUtils.dpToPx(context, MORE_ARROW_PADDING_DP);
		ImageView arrow = new ImageView(context);
		arrow.setImageResource(R.drawable.ic_chevron_down);
		arrow.setImageTintList(ColorStateList.valueOf(
						ViewUtils.themeColor(context, androidx.appcompat.R.attr.colorPrimary)));
		arrow.setPadding(padding, padding, padding, padding);
		TypedValue ripple = new TypedValue();
		if (context.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true)) {
			arrow.setBackgroundResource(ripple.resourceId);
		}
		arrow.setContentDescription(context.getString(R.string.settings_more));
		arrow.setVisibility(View.GONE);
		content.addView(arrow, new FrameLayout.LayoutParams(size, size, Gravity.TOP | Gravity.CENTER_HORIZONTAL));

		// level with Close: centres on one line wherever the dialog sits
		int[] closeAt = new int[2];
		int[] contentAt = new int[2];
		Runnable place = () -> {
			close.getLocationInWindow(closeAt);
			content.getLocationInWindow(contentAt);
			arrow.setTranslationY(closeAt[1] - contentAt[1] + (close.getHeight() - size) / 2f);
		};
		Runnable update = () -> ViewUtils.animateViewAlpha(arrow,
						scroll.canScrollVertically(1) ? 1f : 0f, View.GONE);
		content.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> place.run());
		scroll.setOnScrollChangeListener((NestedScrollView.OnScrollChangeListener)
						(v, x, y, oldX, oldY) -> update.run());
		// rows that show or grow change what's left below
		View.OnLayoutChangeListener relayout = (v, l, t, r, b, ol, ot, or, ob) -> update.run();
		scroll.addOnLayoutChangeListener(relayout);
		if (scroll.getChildCount() > 0) scroll.getChildAt(0).addOnLayoutChangeListener(relayout);
		arrow.setOnClickListener(v -> scroll.smoothScrollBy(0, scroll.getHeight() * 4 / 5));
	}

	private static boolean isNight(@NonNull Configuration config) {
		return (config.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
	}

	private static final String PENDING_SIZE = "…";
	private static final float MORE_ARROW_DP = 40f;
	private static final float MORE_ARROW_PADDING_DP = 6f;

	/**
	 * Measures the cache in the background and shows its size. With {@code clear} first clears the
	 * WebView cache (main thread) and then our caches; downloads, history, queue, sign-in and
	 * settings stay.
	 */
	private static void showCacheSize(@NonNull Activity activity, @NonNull TextView view,
	                                  @NonNull AppGraph.CacheUsage[] usage, boolean clear) {
		AppGraph app = AppGraph.of(activity);
		if (clear) app.clearMainThreadCaches();
		usage[0] = null;
		view.setText(PENDING_SIZE);
		app.executor().execute(() -> {
			if (clear) app.clearCaches();
			AppGraph.CacheUsage measured = app.cacheUsage();
			activity.runOnUiThread(() -> {
				usage[0] = measured;
				view.setText(Formatter.formatFileSize(activity, measured.total()));
				if (clear) ToastUtils.show(activity, R.string.cache_cleared);
			});
		});
	}

	/** Watch history, watched marks and the queue, which Clear cache empties too. Main thread. */
	private static void clearHistory(@NonNull Activity activity, @NonNull ContentFilters filters) {
		AppGraph app = AppGraph.of(activity);
		app.watchHistory().clear();
		app.queueRepository().clear();
		filters.clearWatched();
	}

	/** The total, and once measured what it's made of. */
	@NonNull
	private static String clearMessage(@NonNull Activity activity, @NonNull CharSequence total,
	                                   @Nullable AppGraph.CacheUsage usage) {
		String message = activity.getString(R.string.clear_cache_confirm, total);
		if (usage == null) return message;
		return message + "\n\n" + activity.getString(R.string.clear_cache_breakdown,
						Formatter.formatFileSize(activity, usage.video()),
						Formatter.formatFileSize(activity, usage.pictures()),
						Formatter.formatFileSize(activity, usage.other()));
	}

	private static void enable(@NonNull View row, @NonNull Slider slider, boolean enabled) {
		slider.setEnabled(enabled);
		row.setAlpha(enabled ? 1f : DISABLED_ALPHA);
	}

	@NonNull
	private static String versionName(@NonNull Activity activity) {
		try {
			String name = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName;
			return name != null ? name : "";
		} catch (PackageManager.NameNotFoundException e) {
			return "";
		}
	}

	private record Form(@NonNull Activity activity, @NonNull LayoutInflater inflater, @NonNull ViewGroup content) {
		/** Adds a titled group, returns the container for its rows. */
		@NonNull
		ViewGroup section(@StringRes int title) {
			View section = inflater.inflate(R.layout.item_settings_section, content, false);
			((TextView) section.findViewById(R.id.section_title)).setText(title);
			content.addView(section);
			return section.findViewById(R.id.section_rows);
		}

		@NonNull
		MaterialSwitch toggle(@NonNull ViewGroup group, @StringRes int title, @StringRes int summary, boolean checked) {
			View row = row(group, R.layout.item_settings_switch, title, summary);
			MaterialSwitch toggle = row.findViewById(R.id.setting_switch);
			toggle.setChecked(checked);
			row.setOnClickListener(v -> toggle.toggle());
			return toggle;
		}

		/** 0–100% slider with the value next to the title. */
		@NonNull
		Slider percentSlider(@NonNull ViewGroup group, @StringRes int title, @StringRes int summary,
		                     @StringRes int description, int from, int to, int value) {
			View row = row(group, R.layout.item_settings_slider, title, summary);
			TextView valueView = row.findViewById(R.id.setting_value);
			Slider slider = row.findViewById(R.id.setting_slider);
			slider.setValueFrom(from);
			slider.setValueTo(to);
			slider.setStepSize(5);
			// slider only takes whole steps in range
			int clamped = Math.max(from, Math.min(to, value));
			slider.setValue(from + Math.round((clamped - from) / 5f) * 5);
			slider.setContentDescription(activity.getString(description));
			valueView.setText(activity.getString(R.string.percent_value, Math.round(slider.getValue())));
			slider.addOnChangeListener((s, v, fromUser) ->
							valueView.setText(activity.getString(R.string.percent_value, Math.round(v))));
			return slider;
		}

		/** Row showing a value; returned so the caller can make it open a picker. */
		@NonNull
		View value(@NonNull ViewGroup group, @StringRes int title, @StringRes int summary, @NonNull String value) {
			View row = row(group, R.layout.item_settings_value, title, summary);
			((TextView) row.findViewById(R.id.setting_value)).setText(value);
			return row;
		}

		@NonNull
		private View row(@NonNull ViewGroup group, @LayoutRes int layout, @StringRes int title, @StringRes int summary) {
			View row = inflater.inflate(layout, group, false);
			((TextView) row.findViewById(R.id.setting_title)).setText(title);
			TextView summaryView = row.findViewById(R.id.setting_summary);
			if (summary != 0) summaryView.setText(summary);
			else summaryView.setVisibility(View.GONE);
			group.addView(row);
			return row;
		}
	}

	@NonNull
	private static ChoiceRow<GestureAction.Vertical> verticalRow(@NonNull Form form, @NonNull ViewGroup group,
	                                                            @StringRes int title,
	                                                            @NonNull GestureAction.Vertical current) {
		GestureAction.Vertical[] values = GestureAction.Vertical.values();
		return new ChoiceRow<>(form, group, title, 0, values, labels(values, value -> value.label), current);
	}

	@NonNull
	private static <T> int[] labels(@NonNull T[] values, @NonNull ToIntFunction<T> label) {
		int[] out = new int[values.length];
		for (int i = 0; i < values.length; i++) out[i] = label.applyAsInt(values[i]);
		return out;
	}

	private static final class ChoiceRow<T> {
		@NonNull
		T value;
		@NonNull
		private final View row;

		ChoiceRow(@NonNull Form form, @NonNull ViewGroup group, @StringRes int title, @StringRes int summary,
		          @NonNull T[] values, @NonNull int[] labels, @NonNull T current) {
			this(form, group, title, summary, values, labels, labels, current);
		}

		/**
		 * @param labels      choices as listed in the picker
		 * @param shortLabels same, short enough for next to the title
		 */
		ChoiceRow(@NonNull Form form, @NonNull ViewGroup group, @StringRes int title, @StringRes int summary,
		          @NonNull T[] values, @NonNull int[] labels, @NonNull int[] shortLabels, @NonNull T current) {
			this.value = current;
			Activity activity = form.activity();
			String[] names = new String[labels.length];
			String[] shortNames = new String[shortLabels.length];
			for (int i = 0; i < labels.length; i++) {
				names[i] = activity.getString(labels[i]);
				shortNames[i] = activity.getString(shortLabels[i]);
			}
			row = form.value(group, title, summary, shortNames[indexOf(values, current)]);
			TextView valueView = row.findViewById(R.id.setting_value);
			row.setOnClickListener(v -> Dialogs.builder(activity)
							.setTitle(title)
							.setSingleChoiceItems(names, indexOf(values, value), (dialog, which) -> {
								value = values[which];
								valueView.setText(shortNames[which]);
								dialog.dismiss();
							})
							.setNegativeButton(R.string.cancel, null)
							.show());
		}

		void setEnabled(boolean enabled) {
			row.setEnabled(enabled);
			row.setAlpha(enabled ? 1f : DISABLED_ALPHA);
		}

		private static <T> int indexOf(@NonNull T[] values, @NonNull T value) {
			for (int i = 0; i < values.length; i++) {
				if (values[i].equals(value)) return i;
			}
			return 0;
		}
	}

	private static final class QualityRow {
		@NonNull
		String quality;

		QualityRow(@NonNull Form form, @NonNull ViewGroup group, @StringRes int title,
		           @StringRes int summary, @NonNull String quality) {
			this.quality = quality;
			View row = form.value(group, title, summary, quality);
			TextView valueView = row.findViewById(R.id.setting_value);
			row.setOnClickListener(v -> {
				String[] options = PlayerPreferences.QUALITIES;
				Dialogs.builder(form.activity())
								.setTitle(title)
								.setSingleChoiceItems(options, closest(options, this.quality), (dialog, which) -> {
									this.quality = options[which];
									valueView.setText(this.quality);
									dialog.dismiss();
								})
								.setNegativeButton(R.string.cancel, null)
								.show();
			});
		}

		/** Offered quality closest to the saved one (could be a player pick like "720p60"). */
		private static int closest(@NonNull String[] options, @NonNull String quality) {
			int height = StringUtils.parseHeight(quality);
			int best = -1;
			for (int i = 0; i < options.length; i++) {
				if (StringUtils.parseHeight(options[i]) <= height) best = i;
			}
			return best;
		}
	}
}
