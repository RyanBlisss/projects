package dev.redline.module.combat;

import dev.redline.Redline;
import dev.redline.event.events.AttackEvent;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.CombatUtil;
import dev.redline.util.InventoryUtil;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Mace swap: when you hit while falling far enough for a smash, the mace from your hotbar is selected
 * just before the hit (a number-key press), then your previous item comes back after {@code SwitchBack}
 * ticks. Lets you carry a sword and still land mace smashes.
 * <p>
 * {@code StunSlam}: if the target is blocking with a shield, your axe hits first and the mace right
 * after, in the same tick — the axe disables the shield, so the smash lands.
 * <p>
 * <b>Smash timing for the attack modules.</b> A smash only happens if the hit lands while you are
 * falling more than 1.5 blocks. KillAura, MultiAura and TriggerBot hit as soon as their cooldown is
 * charged, so on a jump they used to swing on the way UP — spending the cooldown on a weak normal hit,
 * so nothing was ready by the time you were falling fast enough. They now ask {@link #shouldHold}
 * first: while a smash is genuinely on its way they keep the hit (and let the cooldown charge), and
 * strike the moment {@code MinFall} is reached — which is exactly when this module swaps to the mace.
 */
public final class AutoMace extends Module {
	private final NumberSetting minFall = number("MinFall", "Only swap when falling at least this far (smash needs > 1.5)", 2.0, 1.6, 20.0, 0.1);
	private final BoolSetting switchBack = bool("SwitchBack", "Reselect your previous item afterwards", true);
	private final NumberSetting switchBackDelay = when(switchBack::isOn, number("SwitchBackDelay", "Ticks before switching back", 2, 0, 20, 1));
	private final BoolSetting stunSlam = bool("StunSlam", "Against a shield: hit with your axe first, then the mace, in the same tick", true);

	/** Set while the axe hit of a stun slam is being sent (it goes through attack() again). */
	private boolean stunning;

	private int previousSlot = -1;
	private int backIn;

	public AutoMace() {
		super("AutoMace", "Swaps to your mace for smash hits", Category.Combat, Style.Ghost);
		on(AttackEvent.Pre.class, e -> beforeAttack(mc.player, e.target()));
		on(TickEvent.Pre.class, e -> {
			if (previousSlot >= 0 && backIn-- <= 0) {
				InventoryUtil.selectSlot(previousSlot);
				previousSlot = -1;
			}
		});
	}

	private void beforeAttack(LocalPlayer player, Entity target) {
		if (stunning || player.fallDistance < minFall.getDouble() || player.isFallFlying()) {
			return;
		}
		int mace = InventoryUtil.findHotbar(stack -> stack.is(Items.MACE));
		if (mace < 0) {
			return;
		}
		boolean slam = stunSlam.isOn() && AutoStun.isBlocking(target);
		int axe = slam ? InventoryUtil.findHotbar(CombatUtil::disablesShields) : -1;
		if (player.getMainHandItem().is(Items.MACE) && axe < 0) {
			return; // already a plain smash
		}
		if (switchBack.isOn() && previousSlot < 0) {
			previousSlot = player.getInventory().getSelectedSlot();
			backIn = switchBackDelay.getInt();
		}
		if (axe >= 0) {
			stunning = true;
			try {
				InventoryUtil.selectSlot(axe);
				mc.gameMode.attack(player, target); // the stun: disables the shield
			} finally {
				stunning = false;
			}
		}
		InventoryUtil.selectSlot(mace); // the attack in progress becomes the smash
	}

	/**
	 * Whether an attack module should hold its hit this tick because a mace smash is coming.
	 * <p>
	 * True only while ALL of these hold: AutoMace is on, there is a mace in the hotbar, you are airborne
	 * in a way that can smash (not gliding, swimming, climbing, riding or flying), you have not fallen
	 * {@code MinFall} yet, and you WILL before landing. That last part matters: an ordinary jump peaks
	 * around 1.25 blocks and never reaches a smash, so without it every normal jump would silently eat
	 * your hits. Those small hops keep hitting normally.
	 */
	public static boolean shouldHold(LocalPlayer player) {
		AutoMace self = Redline.modules().get(AutoMace.class);
		return self != null && self.isEnabled() && self.smashComing(player);
	}

	private boolean smashComing(LocalPlayer player) {
		if (player.onGround() || player.isFallFlying() || player.isInWater() || player.isInLava()
			|| player.onClimbable() || player.isPassenger() || player.getAbilities().flying) {
			return false;
		}
		if (InventoryUtil.findHotbar(stack -> stack.is(Items.MACE)) < 0) {
			return false;
		}
		double need = minFall.getDouble();
		if (player.fallDistance >= need) {
			return false; // the smash is here — hit now
		}
		return expectedFall(player) >= need;
	}

	/**
	 * How far you will have fallen when you land, from your current motion: on the way up, the drop from
	 * your jump's peak to the ground; on the way down, what you've fallen so far plus what's left.
	 */
	private double expectedFall(LocalPlayer player) {
		double ground = groundBelow(player);
		if (Double.isNaN(ground)) {
			return Double.MAX_VALUE; // nothing solid below within the scan: a long fall
		}
		double vy = player.getDeltaMovement().y;
		if (vy > 0) {
			// Vanilla vertical motion per tick: subtract gravity, then apply drag.
			double y = player.getY();
			for (int i = 0; i < 100 && vy > 0; i++) {
				y += vy;
				vy = (vy - 0.08) * 0.98;
			}
			return y - ground;
		}
		return player.fallDistance + (player.getY() - ground);
	}

	/** Top of the first solid block under your feet (scans 64 blocks), or NaN if there is none. */
	private double groundBelow(LocalPlayer player) {
		BlockPos.MutableBlockPos pos = player.blockPosition().mutable();
		int minY = mc.level.getMinY();
		for (int i = 0; i < 64 && pos.getY() >= minY; i++, pos.move(Direction.DOWN)) {
			VoxelShape shape = mc.level.getBlockState(pos).getCollisionShape(mc.level, pos);
			if (!shape.isEmpty()) {
				double top = pos.getY() + shape.max(Direction.Axis.Y);
				if (top <= player.getY() + 1.0E-6) {
					return top;
				}
			}
		}
		return Double.NaN;
	}

	@Override
	public String hudInfo() {
		return minFall.display();
	}
}
