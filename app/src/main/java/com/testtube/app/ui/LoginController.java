package com.testtube.app.ui;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.testtube.app.Constant;
import com.testtube.app.R;

import java.util.Locale;
import java.util.regex.Pattern;

public final class LoginController {
	private static final String LOGIN_URL =
					"https://accounts.google.com/ServiceLogin?service=youtube&passive=true"
									+ "&continue=https%3A%2F%2Fm.youtube.com%2F";

	@NonNull
	private final Activity activity;
	@Nullable
	private WebView webView;
	@Nullable
	private ViewGroup overlay;
	@Nullable
	private Runnable onCancel;

	public LoginController(@NonNull Activity activity) {
		this.activity = activity;
	}

	public void signOut() {
		CookieManager cookies = CookieManager.getInstance();
		cookies.removeAllCookies(null);
		cookies.flush();
	}

	@SuppressLint("SetJavaScriptEnabled")
	public void show(@NonNull Runnable onComplete, @Nullable Runnable onCancel) {
		this.onCancel = onCancel;
		ViewGroup container = activity.findViewById(R.id.login_container);
		if (container == null) {
			onComplete.run();
			return;
		}
		View view = activity.getLayoutInflater().inflate(R.layout.view_login, container, false);
		container.addView(view);
		container.setVisibility(View.VISIBLE);
		overlay = container;

		CookieManager cookies = CookieManager.getInstance();
		cookies.setAcceptCookie(true);

		webView = view.findViewById(R.id.login_webview);
		WebSettings settings = webView.getSettings();
		settings.setJavaScriptEnabled(true);
		settings.setDomStorageEnabled(true);
		settings.setUserAgentString(Constant.USER_AGENT);
		settings.setMediaPlaybackRequiresUserGesture(false);
		settings.setAllowFileAccess(false);
		settings.setAllowContentAccess(false);
		settings.setGeolocationEnabled(false);
		settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
		cookies.setAcceptThirdPartyCookies(webView, true);
		webView.setWebViewClient(new WebViewClient() {
			@Override
			public void onPageFinished(@NonNull WebView view, @NonNull String url) {
				if (isYoutubeUrl(url)) complete(container, onComplete);
			}

			@Override
			public boolean shouldOverrideUrlLoading(@NonNull WebView view, @NonNull String url) {
				if (isYoutubeUrl(url)) {
					complete(container, onComplete);
					return true;
				}
				return !isSignInUrl(url);
			}

			@Override
			public boolean onRenderProcessGone(@NonNull WebView view, @NonNull RenderProcessGoneDetail detail) {
				if (view == webView) cancel();
				else view.destroy();
				return true;
			}
		});
		webView.loadUrl(LOGIN_URL);
	}

	private void complete(@NonNull ViewGroup container, @NonNull Runnable onComplete) {
		if (webView == null) return;
		WebView view = webView;
		webView = null;
		view.stopLoading();
		view.destroy();
		container.removeAllViews();
		container.setVisibility(View.GONE);
		onComplete.run();
	}

	public boolean handleBack() {
		WebView view = webView;
		if (view == null) return false;
		if (view.canGoBack()) {
			view.goBack();
			return true;
		}
		cancel();
		return true;
	}

	private void cancel() {
		ViewGroup container = overlay;
		Runnable cancelled = onCancel;
		release();
		if (container != null) container.setVisibility(View.GONE);
		if (cancelled != null) cancelled.run();
	}

	public boolean isShowing() {
		return webView != null;
	}

	public void release() {
		WebView view = webView;
		ViewGroup container = overlay;
		webView = null;
		overlay = null;
		onCancel = null;
		if (view != null) {
			view.stopLoading();
			view.destroy();
		}
		if (container != null) container.removeAllViews();
	}

	private static final Pattern GOOGLE_COUNTRY_SIGN_IN =
					Pattern.compile("accounts\\.google\\.(?:co\\.|com\\.)?[a-z]{2,3}");

	private static boolean isSignInUrl(@NonNull String url) {
		if (!url.regionMatches(true, 0, "https://", 0, 8)) return false;
		try {
			String host = Uri.parse(url).getHost();
			if (host == null) return false;
			host = host.toLowerCase(Locale.ROOT);
			return isDomainOrSubdomain(host, Constant.YOUTUBE_DOMAIN)
							|| isDomainOrSubdomain(host, "google.com")
							|| GOOGLE_COUNTRY_SIGN_IN.matcher(host).matches();
		} catch (RuntimeException ignored) {
			return false;
		}
	}

	private static boolean isDomainOrSubdomain(@NonNull String host, @NonNull String domain) {
		return host.equals(domain) || host.endsWith("." + domain);
	}

	private static boolean isYoutubeUrl(@NonNull String url) {
		try {
			String host = Uri.parse(url).getHost();
			return host != null
							&& (host.equals(Constant.YOUTUBE_MOBILE_HOST)
							|| host.equals("www." + Constant.YOUTUBE_DOMAIN)
							|| host.equals(Constant.YOUTUBE_DOMAIN));
		} catch (RuntimeException ignored) {
			return false;
		}
	}
}
