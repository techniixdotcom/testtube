package com.testtube.app.ui.widget;

import android.annotation.SuppressLint;
import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.ViewParent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.textfield.TextInputEditText;

public class NestedScrollableTextInputEditText extends TextInputEditText {
	public NestedScrollableTextInputEditText(@NonNull Context context) {
		super(context);
	}

	public NestedScrollableTextInputEditText(@NonNull Context context, @Nullable AttributeSet attrs) {
		super(context, attrs);
	}

	public NestedScrollableTextInputEditText(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
		super(context, attrs, defStyleAttr);
	}

	@SuppressLint("ClickableViewAccessibility")
	@Override
	public boolean onTouchEvent(MotionEvent event) {
		ViewParent parent = getParent();
		int action = event.getActionMasked();
		if (parent != null) {
			if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
				parent.requestDisallowInterceptTouchEvent(true);
			} else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
				parent.requestDisallowInterceptTouchEvent(false);
			}
		}
		return super.onTouchEvent(event);
	}
}
