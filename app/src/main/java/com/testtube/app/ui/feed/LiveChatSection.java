package com.testtube.app.ui.feed;

import android.annotation.SuppressLint;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.testtube.app.Constant;
import com.testtube.app.R;
import com.testtube.app.util.ViewUtils;

import java.util.Locale;

/** YouTube's live chat page in a WebView, alive only while someone can see it. */
final class LiveChatSection {
	@NonNull
	private final FrameLayout host;
	@NonNull
	private final View hint;
	@Nullable
	private WebView web;
	/** Video the chat page was opened for. */
	@Nullable
	private String videoId;

	LiveChatSection(@NonNull View root) {
		host = root.findViewById(R.id.watch_chat_host);
		hint = root.findViewById(R.id.watch_chat_hint);
	}

	/** Chat shows for live videos only; the hint goes with it. */
	void setVisible(boolean visible) {
		hint.setVisibility(visible ? View.VISIBLE : View.GONE);
		host.setVisibility(visible ? View.VISIBLE : View.GONE);
	}

	/**
	 * Opens chat for {@code videoId}, or closes it when null: a hidden one is a whole browser
	 * doing nothing useful.
	 */
	void show(@Nullable String videoId) {
		if (videoId == null) release();
		else open(videoId);
	}

	/** The next {@link #show} loads the page again, even for the same video. */
	void invalidate() {
		videoId = null;
	}

	/** Closes the browser. */
	void release() {
		videoId = null;
		WebView view = web;
		if (view == null) return;
		web = null;
		host.removeView(view);
		view.stopLoading();
		view.destroy();
	}

	@SuppressLint("SetJavaScriptEnabled")
	private void open(@NonNull String id) {
		if (id.equals(videoId)) return;
		WebView view = web;
		if (view == null) {
			view = new WebView(host.getContext());
			WebSettings settings = view.getSettings();
			settings.setJavaScriptEnabled(true);
			settings.setDomStorageEnabled(true);
			settings.setUserAgentString(Constant.USER_AGENT);
			settings.setAllowFileAccess(false);
			settings.setAllowContentAccess(false);
			settings.setGeolocationEnabled(false);
			settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
			// always dark, no white flash before chat loads
			int surface = ViewUtils.themeColor(host.getContext(), com.google.android.material.R.attr.colorSurface);
			view.setBackgroundColor(surface);
			// stay on YouTube, ignore other links and schemes
			view.setWebViewClient(new WebViewClient() {
				@Override
				public boolean shouldOverrideUrlLoading(WebView page, WebResourceRequest request) {
					Uri uri = request.getUrl();
					String host = uri.getHost();
					boolean youtube = "https".equals(uri.getScheme()) && host != null
									&& (host.equals("youtube.com") || host.endsWith(".youtube.com"));
					return !youtube;
				}

				@Override
				public void onPageFinished(WebView page, String url) {
					page.evaluateJavascript(darkChatScript(surface), null);
				}
			});
			host.addView(view, new FrameLayout.LayoutParams(
							ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
			web = view;
		}
		videoId = id;
		view.loadUrl("https://www.youtube.com/live_chat?is_popout=1&dark_theme=1&v=" + id);
	}

	/**
	 * YouTube's chat goes light unless told otherwise. Keeps its dark attribute set (the page resets
	 * it while loading) and paints the page in our colour.
	 */
	@NonNull
	private static String darkChatScript(int surface) {
		String color = String.format(Locale.ROOT, "#%06X", surface & 0xFFFFFF);
		return "(function(){"
						+ "var h=document.documentElement;"
						+ "var keep=function(){if(!h.hasAttribute('dark'))h.setAttribute('dark','');};"
						+ "keep();"
						+ "new MutationObserver(keep).observe(h,{attributes:true,attributeFilter:['dark']});"
						+ "var s=document.createElement('style');"
						+ "s.textContent='html,body,yt-live-chat-app,yt-live-chat-renderer{background:" + color + " !important}';"
						+ "document.head.appendChild(s);"
						+ "})();";
	}
}
