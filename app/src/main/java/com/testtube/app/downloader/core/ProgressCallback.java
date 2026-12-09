package com.testtube.app.downloader.core;

@FunctionalInterface
public interface ProgressCallback {
	void onProgress(int progress);
}
