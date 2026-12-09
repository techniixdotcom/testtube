package com.testtube.app.player.common;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.os.Build;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class DecoderSupport {
	private static final String MIME_VP9 = "video/x-vnd.on2.vp9";
	private static final String MIME_AV1 = "video/av01";

	private static volatile boolean loaded;
	private static List<MediaCodecInfo.VideoCapabilities> vp9 = List.of();
	private static List<MediaCodecInfo.VideoCapabilities> av1 = List.of();
	private static Boolean overrideVp9;
	private static Boolean overrideAv1;
	private static final Map<String, Boolean> answers = new ConcurrentHashMap<>();

	private DecoderSupport() {
	}

	public static void load() {
		if (loaded) return;
		synchronized (DecoderSupport.class) {
			if (loaded) return;
			List<MediaCodecInfo.VideoCapabilities> hardwareVp9 = new ArrayList<>();
			List<MediaCodecInfo.VideoCapabilities> hardwareAv1 = new ArrayList<>();
			try {
				MediaCodecInfo[] codecs = new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos();
				if (codecs != null) {
					for (MediaCodecInfo info : codecs) {
						if (info.isEncoder() || !isHardware(info)) continue;
						for (String type : info.getSupportedTypes()) {
							if (MIME_VP9.equalsIgnoreCase(type)) addCapabilities(info, type, hardwareVp9);
							if (MIME_AV1.equalsIgnoreCase(type)) addCapabilities(info, type, hardwareAv1);
						}
					}
				}
			} catch (RuntimeException e) {
			}
			vp9 = hardwareVp9;
			av1 = hardwareAv1;
			loaded = true;
		}
	}

	public static boolean hardwareVp9(int width, int height, int fps) {
		load();
		return overrideVp9 != null ? overrideVp9 : supports("vp9", vp9, width, height, fps);
	}

	public static boolean hardwareAv1(int width, int height, int fps) {
		load();
		return overrideAv1 != null ? overrideAv1 : supports("av1", av1, width, height, fps);
	}

	static synchronized void override(boolean hardwareVp9, boolean hardwareAv1) {
		overrideVp9 = hardwareVp9;
		overrideAv1 = hardwareAv1;
		loaded = true;
	}

	static synchronized void reset() {
		overrideVp9 = null;
		overrideAv1 = null;
		answers.clear();
		loaded = false;
	}

	private static void addCapabilities(@NonNull MediaCodecInfo info, @NonNull String type,
	                                    @NonNull List<MediaCodecInfo.VideoCapabilities> out) {
		try {
			MediaCodecInfo.VideoCapabilities video = info.getCapabilitiesForType(type).getVideoCapabilities();
			if (video != null) out.add(video);
		} catch (IllegalArgumentException e) {
		}
	}

	private static boolean supports(@NonNull String family, @NonNull List<MediaCodecInfo.VideoCapabilities> decoders,
	                                int width, int height, int fps) {
		if (decoders.isEmpty()) return false;
		if (width <= 0 || height <= 0) return true;
		return answers.computeIfAbsent(family + ':' + width + 'x' + height + '@' + fps, key -> {
			for (MediaCodecInfo.VideoCapabilities decoder : decoders) {
				if (fits(decoder, width, height, fps) || fits(decoder, height, width, fps)) return true;
			}
			return false;
		});
	}

	private static boolean fits(@NonNull MediaCodecInfo.VideoCapabilities decoder, int width, int height, int fps) {
		try {
			return fps > 0 ? decoder.areSizeAndRateSupported(width, height, fps) : decoder.isSizeSupported(width, height);
		} catch (IllegalArgumentException e) {
			return false;
		}
	}

	private static boolean isHardware(@NonNull MediaCodecInfo info) {
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return info.isHardwareAccelerated();
		String name = info.getName().toLowerCase(Locale.ROOT);
		if (name.startsWith("arc.")) return false;
		return !(name.startsWith("omx.google.")
						|| name.startsWith("omx.ffmpeg.")
						|| (name.startsWith("omx.sec.") && name.contains(".sw."))
						|| name.equals("omx.qcom.video.decoder.hevcswvdec")
						|| name.startsWith("c2.android.")
						|| name.startsWith("c2.google.")
						|| (!name.startsWith("omx.") && !name.startsWith("c2.")));
	}
}
