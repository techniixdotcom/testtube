package com.testtube.app.player.queue;

import androidx.annotation.NonNull;

import java.util.List;

public record QueueState(@NonNull List<QueueItem> items) {
	public QueueState {
		items = List.copyOf(items);
	}
}
