package com.testtube.app.ui.feed;

import android.text.Html;
import android.text.util.Linkify;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.regex.Pattern;

final class DescriptionText {
	private static final Pattern MARKUP = Pattern.compile("<br|<a\\s|</[a-zA-Z]|&amp;|&quot;|&#\\d");

	private DescriptionText() {
	}

	static boolean apply(@NonNull TextView view, @Nullable String text) {
		if (text == null || text.isBlank()) {
			view.setText(null);
			return false;
		}
		if (MARKUP.matcher(text).find()) {
			String html = text.contains("<br") ? text : text.replace("\n", "<br>");
			view.setText(Html.fromHtml(html, Html.FROM_HTML_MODE_LEGACY));
		} else {
			view.setText(text);
			Linkify.addLinks(view, Linkify.WEB_URLS);
		}
		return true;
	}
}
