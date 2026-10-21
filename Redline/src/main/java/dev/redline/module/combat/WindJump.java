package dev.redline.module.combat;

import dev.redline.Redline;
import dev.redline.event.Priority;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.rotation.Rotation;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.CombatUtil;
import dev.redline.util.InventoryUtil;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;

/**
 * The mace launch: a wind charge thrown at your feet as you jump — the combo players do by hand to gain height
 * for a smash. The looking happens server-side (your model turns, your camera doesn't).
 * <ul>
 *   <li>{@code SameTick}: the moment you press jump on the ground, the charge is thrown straight down in that
 *   same tick, before the jump itself happens — jump and click together, the way it's done by hand, so the
 *   blast catches you at the start of the jump.</li>
 *   <li>{@code LookFirst}: the head turns down at {@code TurnSpeed} after the jump and throws when it's there
 *   (no instant head snap, but you're already a little way up).</li>
 * </ul>
 */
public final class WindJump extends Module {
	public enum Timing { SameTick, LookFirst }

	private final EnumSetting<Timing> timing = choice("Timing", "SameTick: throw as you jump. LookFirst: turn down after jumping, then throw", Timing.SameTick);
	private final NumberSetting pitch = number("Pitch", "How far down to look when throwing, degrees", 90, 45, 90, 1);
	private final NumberSetting turnSpeed = when(() -> timing.is(Timing.LookFirst), number("TurnSpeed", "LookFirst: head turn per tick (server-side), degrees", 45, 10, 90, 1));
	private final BoolSetting onlyWithMace = bool("OnlyWithMace", "Only when a mace is in your hotbar", true);

	/** -1 idle; otherwise the launch sequence step. */
	private int step = -1;
	private int previousSlot;
	private boolean jumpWasDown;

	public WindJump() {
		super("WindJump", "Throws a wind charge under you when you jump", Category.Combat, Style.Ghost);
		on(TickEvent.Pre.class, e -> tick(mc.player));
	}

	@Override
	protected void onEnable() {
		step = -1;
	}

	private void tick(LocalPlayer player) {
		boolean jumpDown = mc.options.keyJump.isDown();
		boolean pressed = jumpDown && !jumpWasDown;
		jumpWasDown = jumpDown;

		if (step < 0) {
			if (!pressed || !player.onGround() || mc.gui.screen() != null) {
				return;
			}
			if (onlyWithMace.isOn() && InventoryUtil.findHotbar(s -> s.is(Items.MACE)) < 0) {
				return;
			}
			int charge = InventoryUtil.findHotbar(s -> s.is(Items.WIND_CHARGE));
			if (charge < 0) {
				return;
			}
			if (timing.is(Timing.SameTick)) {
				// Jump + click in one tick: thrown along a straight-down head before this tick's jump.
				Rotation down = new Rotation(player.getYRot(), pitch.getFloat());
				Redline.rotations().request(down, Priority.HIGHEST);
				CombatUtil.throwFromSlot(charge, down);
				return;
			}
			previousSlot = player.getInventory().getSelectedSlot();
			InventoryUtil.selectSlot(charge);
			step = 0;
		}

		if (step == 0) {
			Rotation aim = CombatUtil.silentTurn(new Rotation(player.getYRot(), pitch.getFloat()), turnSpeed.getFloat());
			if (aim.pitch() >= pitch.getFloat() - 1) {
				CombatUtil.withRotation(aim, () -> mc.gameMode.useItem(player, InteractionHand.MAIN_HAND));
				step = 1;
			}
		} else {
			InventoryUtil.selectSlot(previousSlot);
			step = -1;
		}
	}
}
