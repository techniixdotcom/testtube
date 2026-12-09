package com.testtube.app.player.controller.gesture;

public interface WatchDrag {
	boolean begin();

	void moveBy(float dy);

	void release(float velocityY);

	boolean expand();
}
