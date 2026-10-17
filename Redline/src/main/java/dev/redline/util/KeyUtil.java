package dev.redline.util;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

/** The real keyboard/mouse state behind a key binding, for modules that press or release keys for you. */
public final class KeyUtil {
	/** Keys the dev test harness "holds" (it can't press real ones). */
	private static final java.util.Set<KeyMapping> SIMULATED = java.util.concurrent.ConcurrentHashMap.newKeySet();

	private KeyUtil() {
	}

	/** Dev test harness only: treat {@code mapping} as physically held (or not). */
	public static void simulateHeld(KeyMapping mapping, boolean held) {
		if (held) {
			SIMULATED.add(mapping);
		} else {
			SIMULATED.remove(mapping);
		}
	}

	/** Whether the key or mouse button bound to {@code mapping} is physically held right now. */
	public static boolean physicallyDown(KeyMapping mapping) {
		if (SIMULATED.contains(mapping)) {
			return true;
		}
		InputConstants.Key key = InputConstants.getKey(mapping.saveString());
		if (key.getValue() < 0) {
			return false;
		}
		return switch (key.getType()) {
			case KEYBOARD -> InputConstants.isKeyDown(key.getValue());
			case MOUSE -> switch (key.getValue()) {
				case 0 -> Minecraft.getInstance().mouseHandler.isLeftPressed();
				case 1 -> Minecraft.getInstance().mouseHandler.isRightPressed();
				case 2 -> Minecraft.getInstance().mouseHandler.isMiddlePressed();
				default -> false; // side buttons: no way to read them here
			};
		};
	}

	/** Gives {@code mapping} back its real state (after a module held or released it). */
	public static void restore(KeyMapping mapping) {
		mapping.setDown(Minecraft.getInstance().gui.screen() == null && physicallyDown(mapping));
	}
}
