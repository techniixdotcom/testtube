package com.testtube.app.extractor;

import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.testtube.app.net.ClientIdentity;
import com.testtube.app.net.RequestPacer;
import com.testtube.app.net.YoutubeCookies;

import okhttp3.Call;
import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

public final class DownloaderImpl extends Downloader {
	private static final String YOUTUBE_RESTRICTED_MODE_COOKIE = "PREF=f2=8000000";

	private static final String[] CREDENTIAL_HEADERS = {
					"Cookie", "Authorization", "X-Origin", "X-Goog-Visitor-Id", "X-Goog-AuthUser", "X-Goog-PageId"};

	private final OkHttpClient client;
	private final ExtractionSessionScope scope;
	@Nullable
	private volatile Consumer<String> responseListener;

	public DownloaderImpl(OkHttpClient client,
	                      ExtractionSessionScope scope) {
		this.client = client.newBuilder()
						.addNetworkInterceptor(DownloaderImpl::dropCredentialsOffOrigin)
						.callTimeout(0L, TimeUnit.MILLISECONDS)
						.connectTimeout(20L, TimeUnit.SECONDS)
						.writeTimeout(30L, TimeUnit.SECONDS)
						.readTimeout(45L, TimeUnit.SECONDS)
						.build();
		this.scope = scope;
	}

	public void setResponseListener(@Nullable Consumer<String> listener) {
		this.responseListener = listener;
	}

	@Nullable
	ExtractionSession currentSession() {
		return scope.get();
	}

	@NonNull
	static <T> Callable<T> inCallerSession(@NonNull Callable<T> work) {
		return NewPipe.getDownloader() instanceof DownloaderImpl own ? own.scope.bind(work) : work;
	}

	@NonNull
	<T> T withExtractionSession(@NonNull StreamInfoSupplier<T> supplier,
	                            @Nullable ExtractionSession session) throws ExtractionException, IOException {
		ExtractionSession previous = scope.get();
		scope.set(session);
		try {
			return supplier.get();
		} finally {
			scope.set(previous);
		}
	}

	@Override
	public org.schabi.newpipe.extractor.downloader.Response execute(@NonNull org.schabi.newpipe.extractor.downloader.Request request) throws IOException, ReCaptchaException {
		String httpMethod = request.httpMethod() != null ? request.httpMethod() : "GET";
		String url = request.url();
		final Map<String, List<String>> headers = request.headers();
		byte[] dataToSend = request.dataToSend();
		String host = YoutubeCookies.hostOf(url);
		boolean youtube = ClientIdentity.isYoutubeApiOrSite(host);
		boolean appClient = isAppClientRequest(headers);

		RequestBody requestBody = null;
		if (dataToSend != null) requestBody = RequestBody.create(dataToSend);

		final Request.Builder builder = new Request.Builder().url(url).method(httpMethod, requestBody)
						.header("User-Agent", ClientIdentity.userAgentFor(host));
		if (youtube && !appClient && !hasHeader(headers, "Accept-Language")) {
			builder.header("Accept-Language", ClientIdentity.acceptLanguage());
		}
		ExtractionSession session = scope.get();
		AuthContext auth = session != null && !appClient ? session.getAuth() : null;
		String storedCookies = auth != null && auth.cookies() != null ? auth.cookies()
						: appClient ? null : YoutubeCookies.forUrl(url);
		String mergedCookies = mergeCookies(YoutubeCookies.isYoutubeHost(host) ? storedCookies : null, null);

		if (headers != null) {
			for (final Map.Entry<String, List<String>> entry : headers.entrySet()) {
				String headerName = entry.getKey();
				if ("cookie".equalsIgnoreCase(headerName)) {
					mergedCookies = mergeCookies(mergedCookies, String.join("; ", entry.getValue()));
					continue;
				}
				builder.removeHeader(headerName);
				for (String value : entry.getValue()) {
					builder.addHeader(headerName, value);
				}
			}
		}
		String restricted = getRestrictedModeCookie(url, mergedCookies);
		if (restricted != null) mergedCookies = mergeCookies(mergedCookies, restricted);
		YoutubeAuth.Result authHeaders = YoutubeAuth.headers(url, auth, System.currentTimeMillis());
		for (Map.Entry<String, String> entry : authHeaders.headers().entrySet()) {
			if (hasHeader(headers, entry.getKey())) {
				continue;
			}
			builder.header(entry.getKey(), entry.getValue());
		}
		if (!mergedCookies.isEmpty()) {
			builder.header("Cookie", mergedCookies);
		}

		BooleanSupplier cancelled = session != null ? session::isCancelled : null;
		RequestPacer.Slot slot = youtube
						? RequestPacer.acquire(cancelled, session != null && session.isBackground())
						: null;
		if (host != null) builder.tag(Origin.class, new Origin(host));
		Call call = client.newCall(builder.build());
		ExtractionSession.Cancellable stop = call::cancel;
		if (session != null) session.register(stop);

		org.schabi.newpipe.extractor.downloader.Response result;
		try (Response response = call.execute()) {
			if (youtube && !appClient) YoutubeCookies.store(url, response.headers("Set-Cookie"));
			if (response.code() == 429) {
				RequestPacer.onSlowDown(retryAfterMs(response.header("Retry-After")));
				throw new ReCaptchaException("ReCaptcha Challenge requested", url);
			}

			result = new org.schabi.newpipe.extractor.downloader.Response(response.code(), response.message(),
							response.headers().toMultimap(), response.body().string(), url);
		} catch (IOException e) {
			if (session != null && session.isCancelled()) {
				InterruptedIOException interrupted = new InterruptedIOException("Extraction canceled");
				interrupted.initCause(e);
				throw interrupted;
			}
			throw e;
		} finally {
			if (session != null) session.unregister(stop);
			if (slot != null) slot.close();
		}
		Consumer<String> listener = responseListener;
		if (listener != null) {
			try {
				listener.accept(result.responseBody());
			} catch (RuntimeException e) {
				Log.w("DownloaderImpl", "response listener failed", e);
			}
		}
		return result;
	}

	@NonNull
	private static Response dropCredentialsOffOrigin(@NonNull Interceptor.Chain chain) throws IOException {
		Request request = chain.request();
		Origin origin = request.tag(Origin.class);
		String host = request.url().host();
		if (origin == null || origin.host().equalsIgnoreCase(host) || YoutubeCookies.isYoutubeHost(host)) {
			return chain.proceed(request);
		}
		Request.Builder stripped = request.newBuilder();
		for (String header : CREDENTIAL_HEADERS) stripped.removeHeader(header);
		return chain.proceed(stripped.build());
	}

	private record Origin(@NonNull String host) {
	}

	private static long retryAfterMs(@Nullable String retryAfter) {
		if (retryAfter == null) return 0L;
		try {
			return Math.min(10L * 60L, Math.max(0L, Long.parseLong(retryAfter.trim()))) * 1000L;
		} catch (NumberFormatException e) {
			return 0L;
		}
	}

	@NonNull
	static String mergeCookies(@Nullable String base, @Nullable String overrides) {
		Map<String, String> byName = new LinkedHashMap<>();
		for (String header : new String[]{base, overrides}) {
			if (header == null) continue;
			for (String part : header.split(";")) {
				String cookie = part.trim();
				if (cookie.isEmpty()) continue;
				int equals = cookie.indexOf('=');
				String name = equals < 0 ? cookie : cookie.substring(0, equals).trim();
				byName.remove(name);
				byName.put(name, cookie);
			}
		}
		return String.join("; ", byName.values());
	}

	@Nullable
	private String getRestrictedModeCookie(@NonNull String url,
	                                       @Nullable String cookies) {
		if (!YoutubeCookies.isYoutubeHost(YoutubeCookies.hostOf(url))) return null;
		if (cookies != null && cookies.contains("PREF=")) return null;
		return YOUTUBE_RESTRICTED_MODE_COOKIE;
	}

	private boolean isAppClientRequest(@Nullable Map<String, List<String>> headers) {
		if (headers == null) {
			return false;
		}
		for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
			if (entry.getValue() == null) {
				continue;
			}
			boolean agent = "user-agent".equalsIgnoreCase(entry.getKey());
			boolean clientName = "x-youtube-client-name".equalsIgnoreCase(entry.getKey());
			for (String value : entry.getValue()) {
				if (value == null) {
					continue;
				}
				if (agent && value.startsWith("com.google.")) {
					return true;
				}
				if (clientName && value.equals(TvSuggestions.CLIENT_ID)) {
					return true;
				}
			}
		}
		return false;
	}

	private boolean hasHeader(@Nullable Map<String, List<String>> headers,
	                          @NonNull String name) {
		if (headers == null) {
			return false;
		}
		for (String key : headers.keySet()) {
			if (name.equalsIgnoreCase(key)) {
				return true;
			}
		}
		return false;
	}

	@FunctionalInterface
	interface StreamInfoSupplier<T> {
		T get() throws ExtractionException, IOException;
	}
}
