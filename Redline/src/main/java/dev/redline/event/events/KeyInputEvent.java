package dev.redline.event.events;

import com.mojang.blaze3d.platform.InputConstants;

/**
 * Raw keyboard input for the game window.
 *
 * @param action     {@link InputConstants#PRESS}, {@link InputConstants#RELEASE} or {@link InputConstants#REPEAT}
 * @param screenOpen whether a GUI screen (chat, inventory, menu, ...) had focus
 */
public record KeyInputEvent(InputConstants.Key key, int action, boolean screenOpen) {
	public boolean isPress() {
		return action == InputConstants.PRESS;
	}
}
