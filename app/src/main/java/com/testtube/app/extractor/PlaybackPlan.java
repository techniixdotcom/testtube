package com.testtube.app.extractor;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

public class PlaybackPlan {
	@NonNull
	private PlaybackMode mode = PlaybackMode.NONE;
	@Nullable
	private Delivery delivery;
	@Nullable
	private StreamCandidate videoCandidate;
	@Nullable
	private StreamCandidate audioCandidate;
	@Nullable
	private StreamCandidate muxedCandidate;

	@Nullable
	public String getManifestUrl() {
		return delivery != null ? delivery.getUrl() : null;
	}

	@NonNull
	public PlaybackMode getMode() {
		return mode;
	}

	public void setMode(@NonNull PlaybackMode mode) {
		this.mode = mode;
	}

	@Nullable
	public Delivery getDelivery() {
		return delivery;
	}

	public void setDelivery(@Nullable Delivery delivery) {
		this.delivery = delivery;
	}

	@Nullable
	public StreamCandidate getVideoCandidate() {
		return videoCandidate;
	}

	public void setVideoCandidate(@Nullable StreamCandidate videoCandidate) {
		this.videoCandidate = videoCandidate;
	}

	@Nullable
	public StreamCandidate getAudioCandidate() {
		return audioCandidate;
	}

	public void setAudioCandidate(@Nullable StreamCandidate audioCandidate) {
		this.audioCandidate = audioCandidate;
	}

	@Nullable
	public StreamCandidate getMuxedCandidate() {
		return muxedCandidate;
	}

	public void setMuxedCandidate(@Nullable StreamCandidate muxedCandidate) {
		this.muxedCandidate = muxedCandidate;
	}
}
