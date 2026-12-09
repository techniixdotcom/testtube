package com.testtube.app.ui.feed;

import android.annotation.SuppressLint;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.RenderProcessGoneDetail;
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

final class LiveChatSection {
	@NonNull
	private final FrameLayout host;
	@NonNull
	private final View hint;
	@Nullable
	private WebView web;
	@Nullable
	private String videoId;

	LiveChatSection(@NonNull View root) {
		host = root.findViewById(R.id.watch_chat_host);
		hint = root.findViewById(R.id.watch_chat_hint);
	}

	void setVisible(boolean visible) {
		hint.setVisibility(visible ? View.VISIBLE : View.GONE);
		host.setVisibility(visible ? View.VISIBLE : View.GONE);
	}

	void show(@Nullable String videoId) {
		if (videoId == null) release();
		else open(videoId);
	}

	void invalidate() {
		videoId = null;
	}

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
			int surface = ViewUtils.themeColor(host.getContext(), com.google.android.material.R.attr.colorSurface);
			view.setBackgroundColor(surface);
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

				@Override
				public boolean onRenderProcessGone(WebView page, RenderProcessGoneDetail detail) {
					if (page == web) release();
					else page.destroy();
					return true;
				}
			});
			host.addView(view, new FrameLayout.LayoutParams(
							ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
			web = view;
		}
		videoId = id;
		view.loadUrl("https://www.youtube.com/live_chat?is_popout=1&dark_theme=1&v=" + id);
	}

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
