package dev.redline.dev;

import com.mojang.blaze3d.platform.InputConstants;
import dev.redline.Redline;
import dev.redline.event.Listener;
import dev.redline.event.Priority;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Module;
import dev.redline.module.client.MenuModule;
import dev.redline.module.combat.KillAura;
import dev.redline.module.combat.Reach;
import dev.redline.module.combat.Velocity;
import dev.redline.module.movement.Speed;
import dev.redline.module.movement.Sprint;
import dev.redline.module.movement.Step;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.input.KeyEvent;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Dev-only visual check: {@code ./gradlew runClient -PdevCapture} sets {@code redline.devCapture}.
 * Once in a world it walks through the HUD, menu, a settings window, workspaces and chat output,
 * saving screenshots to {@code run/screenshots/redline-*.png}, then restores module states.
 * Does nothing in normal play.
 */
public final class DevCapture {
	private static final List<Class<? extends Module>> SHOWCASE = List.of(
		Sprint.class, Speed.class, Step.class, KillAura.class, Reach.class, Velocity.class);

	private static int ticks;
	private static final Map<Module, Boolean> saved = new HashMap<>();

	private DevCapture() {
	}

	public static void installIfRequested() {
		if (Boolean.getBoolean("redline.devCapture")) {
			Redline.EVENTS.subscribe(new Listener<>(TickEvent.Post.class, e -> tick(), Priority.LOWEST, "DevCapture"));
			Redline.LOGGER.info("DevCapture armed");
		}
	}

	private static void tick() {
		Minecraft mc = Minecraft.getInstance();
		if (ticks == 0 && mc.gui.screen() != null) {
			return; // wait until the loading screen is gone
		}
		switch (++ticks) {
			case 40 -> SHOWCASE.forEach(type -> {
				Module module = Redline.modules().get(type);
				saved.put(module, module.isEnabled());
				module.setEnabled(true);
			});
			case 80 -> shot(mc, "01-hud");
			case 90 -> Redline.modules().get(MenuModule.class).setEnabled(true);
			case 125 -> shot(mc, "02-menu");
			case 130 -> key(mc, InputConstants.KEY_DOWN, InputConstants.KEYCODE_DOWN);
			case 132 -> key(mc, InputConstants.KEY_RETURN, InputConstants.KEYCODE_RETURN);
			case 165 -> shot(mc, "03-settings");
			case 170 -> key(mc, InputConstants.KEY_TAB, InputConstants.KEYCODE_TAB); // settings → combat window
			case 174 -> key(mc, InputConstants.KEY_RETURN, InputConstants.KEYCODE_RETURN);
			case 205 -> shot(mc, "04-killaura-settings");
			case 210 -> key(mc, InputConstants.KEY_ESCAPE, 27);
			case 212 -> key(mc, InputConstants.KEY_RIGHT, InputConstants.KEYCODE_RIGHT);
			case 245 -> shot(mc, "05-workspace2");
			case 250 -> key(mc, InputConstants.KEY_RIGHT, InputConstants.KEYCODE_RIGHT);
			case 285 -> shot(mc, "06-workspace3");
			case 290 -> key(mc, InputConstants.KEY_RIGHT, InputConstants.KEYCODE_RIGHT);
			case 325 -> shot(mc, "07-packets");
			case 327 -> key(mc, InputConstants.KEY_UP, InputConstants.KEYCODE_UP);
			case 329 -> key(mc, InputConstants.KEY_RETURN, InputConstants.KEYCODE_RETURN);
			case 360 -> shot(mc, "08-inspect");
			case 365 -> {
				mc.gui.setScreen(null);
				Redline.commands().dispatch("get killaura");
				Redline.commands().dispatch("list");
			}
			case 395 -> shot(mc, "09-chat");
			case 405 -> {
				saved.forEach(Module::setEnabled);
				Redline.LOGGER.info("DevCapture done");
			}
			default -> {
			}
		}
	}

	private static void key(Minecraft mc, int scancode, int keycode) {
		if (mc.gui.screen() != null) {
			mc.gui.screen().keyPressed(new KeyEvent(scancode, keycode, 0));
		}
	}

	private static void shot(Minecraft mc, String name) {
		Screenshot.grab(mc.gameDirectory, "redline-" + name + ".png", mc.gameRenderer.mainRenderTarget(), 1,
			message -> Redline.LOGGER.info("DevCapture saved {}", name));
	}
}
