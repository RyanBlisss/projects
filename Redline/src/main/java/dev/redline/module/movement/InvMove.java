package dev.redline.module.movement;

import com.mojang.blaze3d.platform.InputConstants;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.ui.click.ClickGuiScreen;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;

import java.util.ArrayList;
import java.util.List;

/**
 * Walk while an inventory is open: movement keys are read straight from the keyboard, since vanilla
 * ignores them behind screens.
 * <ul>
 *   <li><b>Ghost</b>: only your own inventory.</li>
 *   <li><b>Blatant</b>: any container (chests, furnaces, ...).</li>
 * </ul>
 * {@code ClickGui}: also in Redline's own menu (both styles — the server never sees it).
 */
public final class InvMove extends Module {
	private final BoolSetting jump = bool("Jump", "Also allow jumping", true);
	private final BoolSetting sprint = bool("Sprint", "Also allow sprinting", true);
	private final BoolSetting clickGui = bool("ClickGui", "Also walk while Redline's menu (Right Shift) is open, unless you're typing in it", true);

	private boolean active;

	public InvMove() {
		super("InvMove", "Walk with inventories open", Category.Movement, Style.Ghost, Style.Blatant);
		on(TickEvent.Pre.class, e -> tick());
	}

	@Override
	protected void onDisable() {
		if (active) {
			keys().forEach(k -> k.setDown(false));
			active = false;
		}
	}

	private List<KeyMapping> keys() {
		List<KeyMapping> keys = new ArrayList<>(List.of(mc.options.keyUp, mc.options.keyDown, mc.options.keyLeft, mc.options.keyRight));
		if (jump.isOn()) {
			keys.add(mc.options.keyJump);
		}
		if (sprint.isOn()) {
			keys.add(mc.options.keySprint);
		}
		return keys;
	}

	private boolean allowed(Screen screen) {
		if (screen instanceof ClickGuiScreen gui) {
			return clickGui.isOn() && !gui.isTyping(); // Redline's own menu: invisible to the server
		}
		return style() == Style.Ghost ? screen instanceof InventoryScreen : screen instanceof AbstractContainerScreen<?>;
	}

	private void tick() {
		Screen screen = mc.gui.screen();
		if (screen != null && allowed(screen)) {
			keys().forEach(k -> k.setDown(physicallyDown(k)));
			active = true;
		} else if (active) {
			// Screen closed: hand the keys back in their real state.
			keys().forEach(k -> k.setDown(screen == null && physicallyDown(k)));
			active = false;
		}
	}

	private static boolean physicallyDown(KeyMapping mapping) {
		InputConstants.Key key = InputConstants.getKey(mapping.saveString());
		return key.getType() == InputConstants.Type.KEYBOARD && key.getValue() >= 0 && InputConstants.isKeyDown(key.getValue());
	}
}
