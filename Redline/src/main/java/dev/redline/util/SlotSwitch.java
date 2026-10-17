package dev.redline.util;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

import java.util.concurrent.ThreadLocalRandom;

/**
 * A visible hotbar switch, like pressing number keys: {@link #hold} selects a slot and keeps it in your
 * hand, {@link #releaseAfter} goes back to what you held before after some ticks. Call {@link #tick} every
 * tick. If you change slots yourself in between, it doesn't switch back over you.
 */
public final class SlotSwitch {
	private int previous = -1;
	private int switchedTo = -1;
	private int backIn = -1;
	/** Ticks since the last switch (a click right after a number key looks inhuman). */
	private int heldFor;

	/** Selects {@code slot} and keeps it until {@link #releaseAfter}. */
	public void hold(int slot) {
		LocalPlayer player = Minecraft.getInstance().player;
		int current = player.getInventory().getSelectedSlot();
		if (previous < 0) {
			previous = current;
		}
		if (current != slot) {
			InventoryUtil.selectSlot(slot);
			heldFor = 0;
		}
		switchedTo = slot;
		backIn = -1;
	}

	/** Switches back after a random {@code min}–{@code max} ticks (0 = this tick). */
	public void releaseAfter(int min, int max) {
		if (previous < 0) {
			return;
		}
		int lo = Math.min(min, max);
		int hi = Math.max(min, max);
		backIn = lo == hi ? lo : ThreadLocalRandom.current().nextInt(lo, hi + 1);
		if (backIn == 0) {
			back();
		}
	}

	public void tick() {
		heldFor++;
		if (previous >= 0 && backIn > 0 && --backIn == 0) {
			back();
		}
	}

	/** Whether a switch is in effect (holding, or waiting to go back). */
	public boolean active() {
		return previous >= 0;
	}

	/** Whether it's holding (not yet told to go back). */
	public boolean holding() {
		return previous >= 0 && backIn < 0;
	}

	/** Ticks since the slot last changed. */
	public int heldFor() {
		return heldFor;
	}

	/** Goes back right now if a switch is in effect (e.g. the module is turning off). */
	public void backNow() {
		if (previous >= 0 && Minecraft.getInstance().player != null) {
			back();
		} else {
			reset();
		}
	}

	/** Forget the switch without going back (e.g. out of a world). */
	public void reset() {
		previous = -1;
		switchedTo = -1;
		backIn = -1;
	}

	private void back() {
		LocalPlayer player = Minecraft.getInstance().player;
		if (player != null && player.getInventory().getSelectedSlot() == switchedTo && previous != switchedTo) {
			InventoryUtil.selectSlot(previous);
		}
		reset();
	}
}
