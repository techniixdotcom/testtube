package com.testtube.app.debug;

import android.app.Activity;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

final class DebugLed {
	private static final int SIZE_DP = 14;
	private static final int MARGIN_DP = 8;
	private static final int LIFT_DP = 96;
	private static final int TOUCH_PADDING_DP = 10;
	private static final int LIT = 0xFFFF1A1A;
	private static final int LIT_EDGE = 0xFFFFFFFF;
	private static final int DARK = 0x66400000;
	private static final int DARK_EDGE = 0x66FFFFFF;

	private DebugLed() {
	}

	static void attach(@NonNull Activity activity) {
		float density = activity.getResources().getDisplayMetrics().density;
		int size = Math.round(SIZE_DP * density);
		int margin = Math.round(MARGIN_DP * density);
		int lift = Math.round(LIFT_DP * density);
		int padding = Math.round(TOUCH_PADDING_DP * density);
		GradientDrawable light = new GradientDrawable();
		light.setShape(GradientDrawable.OVAL);
		View dot = new View(activity);
		dot.setBackground(light);
		FrameLayout led = new FrameLayout(activity);
		led.setPadding(padding, padding, padding, padding);
		led.addView(dot, new FrameLayout.LayoutParams(size, size));
		led.setContentDescription("Debug log");
		led.setOnClickListener(v -> DebugLogDialog.show(activity));
		Runnable refresh = () -> {
			boolean lit = DebugLog.alert();
			light.setColor(lit ? LIT : DARK);
			light.setStroke(Math.max(1, Math.round(density)), lit ? LIT_EDGE : DARK_EDGE);
		};
		refresh.run();
		led.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
			@Override
			public void onViewAttachedToWindow(@NonNull View view) {
				DebugLog.setIndicator(refresh);
				refresh.run();
				ViewCompat.requestApplyInsets(view);
			}

			@Override
			public void onViewDetachedFromWindow(@NonNull View view) {
				DebugLog.clearIndicator(refresh);
			}
		});
		FrameLayout.LayoutParams place = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
						ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
		place.setMargins(0, 0, margin - padding, lift - padding);
		ViewCompat.setOnApplyWindowInsetsListener(led, (view, insets) -> {
			Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
			FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) view.getLayoutParams();
			params.setMargins(0, 0, margin + bars.right - padding, lift + bars.bottom - padding);
			view.setLayoutParams(params);
			return insets;
		});
		activity.addContentView(led, place);
	}
}
