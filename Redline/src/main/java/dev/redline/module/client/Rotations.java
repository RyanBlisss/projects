package dev.redline.module.client;

import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;

/**
 * How silent rotations (Blatant modules: the server and your player model turn, your camera doesn't)
 * end. On: the last rotation is held for {@code Hold} ticks, then turns back to your camera at
 * {@code ReturnSpeed}, and your own model shows it in third person. Off: it snaps straight back to
 * the camera the next tick — a flick most anti-cheats flag.
 */
public final class Rotations extends Module {
	private final NumberSetting hold = number("Hold", "Ticks to keep the last silent rotation after a module stops asking", 3, 0, 40, 1);
	private final NumberSetting returnSpeed = number("ReturnSpeed", "Turning back to your camera, degrees per tick", 35, 5, 180, 1);
	private final BoolSetting showOnModel = bool("ShowOnModel", "Show the silent rotation on your own model (third person)", true);
	private final BoolSetting smoothCamera = bool("SmoothCamera", "Aim modules turn your camera every frame, not in 20 jumps a second", true);
	private final BoolSetting moveFix = bool("MoveFix",
		"While the head is turned silently, pick your movement keys relative to it, so keys, head and movement agree (movement prediction checks)", true);

	public Rotations() {
		super("Rotations", "Silent rotation hold, return and display", Category.Client, Style.Ghost);
		setEnabled(true); // the default; the config can turn it off
	}

	public int hold() {
		return hold.getInt();
	}

	public float returnSpeed() {
		return returnSpeed.getFloat();
	}

	public boolean showOnModel() {
		return showOnModel.isOn();
	}

	public boolean moveFix() {
		return moveFix.isOn();
	}

	public boolean smoothCamera() {
		return smoothCamera.isOn();
	}
}
