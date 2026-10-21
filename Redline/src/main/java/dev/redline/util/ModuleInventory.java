package dev.redline.util;

import dev.redline.Redline;
import dev.redline.event.Listener;
import dev.redline.event.Priority;
import dev.redline.event.events.TickEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Who opened the inventory screen, and when it's time to close it. Ghost modules (AutoTotem, InvManager)
 * open your inventory to work in it, like hands would — and several can share one open screen. A screen a
 * module opened is closed again by this class, a few ticks after the LAST module is done with it; one you
 * opened yourself is never touched.
 * <p>
 * A module calls {@link #open} to open it, and {@link #busy} every tick while it still has work in it.
 */
public final class ModuleInventory {
	/** Ticks of quiet (no module busy) before a module-opened inventory closes: a short human pause. */
	private static final int GRACE_MIN = 2;
	private static final int GRACE_MAX = 4;

	private static Screen owned;
	private static final Map<Object, Integer> lastBusy = new IdentityHashMap<>();
	private static int tick;
	/** Ticks in a row with no movement input (no movement key, sprint or sneak): what the server has seen. */
	private static int idleTicks;
	/** Ticks spent waiting for idle before closing a module-opened screen. */
	private static int closeWaited;
	private static int quietTicks;
	private static int grace = GRACE_MIN;

	private ModuleInventory() {
	}

	public static void init() {
		Redline.EVENTS.subscribe(new Listener<>(TickEvent.Post.class, e -> check(), Priority.LOWEST, "ModuleInventory"));
	}

	/** Opens your inventory for a module (call only when no screen is open). It counts as module-opened. */
	public static void open(Object module) {
		Minecraft mc = Minecraft.getInstance();
		mc.gui.setScreen(new InventoryScreen(mc.player));
		owned = mc.gui.screen();
		busy(module);
	}

	/**
	 * Whether you've had no movement input for {@code ticks} ticks in a row. The server learns about input at the END
	 * of a tick, so a click in the tick you stopped still arrives while it thinks you're moving — and Flatline's
	 * MultiActionsC/D flag inventory clicks and closes while moving. Modules wait for this before clicking.
	 */
	public static boolean inputIdle(int ticks) {
		return idleTicks >= ticks;
	}

	/** The module still has work in the open inventory this tick. */
	public static void busy(Object module) {
		lastBusy.put(module, tick);
		quietTicks = 0;
	}

	/**
	 * Whether any module is working in the open inventory right now (busy this tick or the last two, so the order
	 * in which modules tick doesn't matter). InvMove uses it to stop you from walking while items are handled.
	 */
	public static boolean isWorking() {
		return lastBusy.values().stream().anyMatch(t -> tick - t <= 2);
	}

	/** Whether the open screen was opened by a module (and so will be closed by one). */
	public static boolean isOwned() {
		return owned != null && owned == Minecraft.getInstance().gui.screen();
	}

	private static void check() {
		tick++;
		Minecraft mc = Minecraft.getInstance();
		var player = mc.player;
		if (player != null) {
			var keys = player.input.keyPresses;
			boolean moving = keys.forward() || keys.backward() || keys.left() || keys.right() || keys.shift() || player.isSprinting();
			idleTicks = moving ? 0 : idleTicks + 1;
		}
		if (!isOwned()) {
			owned = null;
			quietTicks = 0;
			return;
		}
		boolean anyBusy = lastBusy.values().stream().anyMatch(t -> tick - t <= 1);
		if (anyBusy) {
			quietTicks = 0;
			grace = ThreadLocalRandom.current().nextInt(GRACE_MIN, GRACE_MAX + 1);
			return;
		}
		if (++quietTicks >= grace) {
			if (!inputIdle(2) && closeWaited++ < 10) {
				return; // closing while the server thinks you're moving is MultiActionsD: wait for it to see you idle
			}
			closeWaited = 0;
			owned = null;
			quietTicks = 0;
			mc.gui.screen().onClose(); // same as Esc
		}
	}
}
