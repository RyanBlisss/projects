package dev.redline.module.combat;

import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.Placer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Base for modules that fill a set of positions with obsidian (Surround, AutoTrap, HoleFill).
 * <ul>
 *   <li><b>Ghost</b>: one block at a time with random pauses; the head turns to each face at {@code TurnSpeed}
 *   (server-side, your camera stays); needs line of sight.</li>
 *   <li><b>Blatant</b>: up to {@code PerTick} blocks per tick with silent rotations, through walls.</li>
 * </ul>
 * Subclasses only say which positions to fill, in order (supporting blocks first).
 */
public abstract class AutoPlaceModule extends Module {
	protected final NumberSetting range = number("Range", "Max reach to a placed block's face", 4.5, 1.0, 6.0, 0.1);
	private final NumberSetting minDelay = ghostOnly(number("MinDelay", "Shortest pause between blocks, ticks", 1, 0, 10, 1));
	private final NumberSetting maxDelay = ghostOnly(number("MaxDelay", "Longest pause between blocks, ticks", 3, 0, 10, 1));
	private final NumberSetting turnSpeed = ghostOnly(number("TurnSpeed", "Head turn per tick toward each face (server-side), degrees", 40, 5, 180, 1));
	private final NumberSetting perTick = blatantOnly(number("PerTick", "Blocks per tick", 4, 1, 12, 1));
	private final BoolSetting swing = bool("Swing", "Play the swing animation (client-side only)", true);

	private int cooldown;

	protected AutoPlaceModule(String name, String description) {
		super(name, description, Category.Combat, Style.Ghost, Style.Blatant);
		on(TickEvent.Pre.class, e -> tick(mc.player));
	}

	/** Positions to fill this tick, in placement order. */
	protected abstract List<BlockPos> positions(LocalPlayer player);

	protected boolean isPlaceable(ItemStack stack) {
		return stack.is(Items.OBSIDIAN) || stack.is(Items.CRYING_OBSIDIAN);
	}

	private void tick(LocalPlayer player) {
		if (cooldown-- > 0 || mc.gui.screen() != null) {
			return;
		}
		int budget = style() == Style.Ghost ? 1 : perTick.getInt();
		boolean placed = false;
		for (BlockPos pos : positions(player)) {
			if (budget <= 0) {
				break;
			}
			Placer.Result result = Placer.place(pos, this::isPlaceable, style(), range.getDouble(), swing.isOn(), turnSpeed.getFloat());
			if (result == Placer.Result.Aiming) {
				break; // stay on this block until the head gets there
			}
			if (result == Placer.Result.Placed) {
				budget--;
				placed = true;
			}
		}
		if (placed && style() == Style.Ghost) {
			int lo = Math.min(minDelay.getInt(), maxDelay.getInt());
			int hi = Math.max(minDelay.getInt(), maxDelay.getInt());
			cooldown = ThreadLocalRandom.current().nextInt(lo, hi + 1);
		}
	}
}
