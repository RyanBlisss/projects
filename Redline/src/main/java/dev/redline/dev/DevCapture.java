package dev.redline.dev;

import com.mojang.blaze3d.platform.InputConstants;
import dev.redline.Redline;
import dev.redline.event.Listener;
import dev.redline.event.Priority;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Module;
import dev.redline.module.client.MenuModule;
import dev.redline.module.render.Breadcrumbs;
import dev.redline.module.render.ESP;
import dev.redline.module.render.Tracers;
import dev.redline.ui.Notifications;
import dev.redline.ui.click.ClickGuiScreen;
import dev.redline.ui.menu.MenuScreen;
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
 * Once in a world it walks through the HUD, the click GUI with settings open, the packet viewer and chat,
 * saving screenshots to {@code run/screenshots/redline-*.png}, then restores module states.
 * Does nothing in normal play.
 */
public final class DevCapture {
	private static final List<Class<? extends Module>> SHOWCASE = List.of(
		Sprint.class, Speed.class, Step.class, KillAura.class, Reach.class, Velocity.class, ESP.class, Tracers.class, Breadcrumbs.class);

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
			case 35 -> {
				// Something for ESP and Tracers to show: a still husk a few blocks ahead.
				var server = mc.getSingleplayerServer();
				if (server != null && mc.player != null) {
					var p = mc.player.position();
					String summon = String.format(java.util.Locale.ROOT, "summon husk %.1f %.1f %.1f {NoAI:1b}", p.x + 4, p.y, p.z + 1);
					server.execute(() -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), summon));
				}
			}
			case 40 -> SHOWCASE.forEach(type -> {
				Module module = Redline.modules().get(type);
				saved.put(module, module.isEnabled());
				module.setEnabled(true);
			});
			case 70 -> {
				Notifications.toggled(Redline.modules().get(KillAura.class));
				Notifications.toggled(Redline.modules().get(Speed.class));
			}
			case 80 -> shot(mc, "01-hud");
			case 90 -> Redline.modules().get(MenuModule.class).setEnabled(true);
			case 125 -> shot(mc, "02-clickgui");
			case 130 -> {
				if (mc.gui.screen() instanceof ClickGuiScreen gui) {
					gui.expand(Redline.modules().get(KillAura.class));
					gui.expand(Redline.modules().get(Speed.class));
				}
			}
			case 165 -> shot(mc, "03-settings");
			case 170 -> mc.gui.setScreen(new MenuScreen(Redline.modules().get(MenuModule.class)).showPackets());
			case 205 -> shot(mc, "04-packets");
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
