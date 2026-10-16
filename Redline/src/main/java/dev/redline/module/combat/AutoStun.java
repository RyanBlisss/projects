package dev.redline.module.combat;

import dev.redline.event.Priority;
import dev.redline.event.events.AttackEvent;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.rotation.RotationUtil;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.CombatUtil;
import dev.redline.util.InventoryUtil;
import dev.redline.util.Targets;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Items;

/**
 * Shield breaker: a target blocking with a shield gets hit with your axe, which disables ("stuns") the
 * shield for a few seconds. Works on your own clicks and on KillAura's hits.
 * <ul>
 *   <li><b>Ghost</b>: the axe is selected for that hit like a number key, and your previous item comes
 *   back after {@code SwitchBackDelay} ticks.</li>
 *   <li><b>Blatant</b>: the axe is swapped in only for the attack packet and back in the same tick (never
 *   visible); with {@code AutoHit}, blocking targets in reach are stunned without clicking.</li>
 * </ul>
 */
public final class AutoStun extends Module {
	private final NumberSetting switchBackDelay = ghostOnly(number("SwitchBackDelay", "Ticks before your previous item comes back", 2, 0, 20, 1));
	private final BoolSetting autoHit = blatantOnly(bool("AutoHit", "Hit blocking targets in reach on its own", true));
	private final NumberSetting range = blatantOnly(when(autoHit::isOn, number("Range", "AutoHit reach, blocks (vanilla 3.00)", 3.00, 1.00, 6.00, 0.05)));
	private final Targets targets = targets(true, false, false);

	private int previousSlot = -1;
	private int backIn;
	private int restoreAfterAttack = -1;

	public AutoStun() {
		super("AutoStun", "Breaks shields with your axe", Category.Combat, Style.Ghost, Style.Blatant);
		targets.settings().forEach(s -> s.visibleWhen(() -> style() == Style.Blatant && autoHit.isOn()));
		// After other attack handlers: if AutoMace turned this hit into a mace smash, leave it alone.
		on(AttackEvent.Pre.class, e -> beforeAttack(mc.player, e.target()), Priority.LOW);
		on(AttackEvent.Post.class, e -> {
			if (restoreAfterAttack >= 0) {
				InventoryUtil.selectSlot(restoreAfterAttack);
				restoreAfterAttack = -1;
			}
		});
		on(TickEvent.Pre.class, e -> tick(mc.player));
	}

	@Override
	protected void onEnable() {
		previousSlot = -1;
		restoreAfterAttack = -1;
	}

	static boolean isBlocking(Entity entity) {
		return entity instanceof LivingEntity living && living.isBlocking();
	}

	private void beforeAttack(LocalPlayer player, Entity target) {
		if (!isBlocking(target) || CombatUtil.disablesShields(player.getMainHandItem()) || player.getMainHandItem().is(Items.MACE)) {
			return;
		}
		int axe = InventoryUtil.findHotbar(CombatUtil::disablesShields);
		if (axe < 0) {
			return;
		}
		int current = player.getInventory().getSelectedSlot();
		if (style() == Style.Ghost) {
			if (previousSlot < 0) {
				previousSlot = current;
			}
			backIn = switchBackDelay.getInt();
		} else {
			restoreAfterAttack = current;
		}
		InventoryUtil.selectSlot(axe);
	}

	private void tick(LocalPlayer player) {
		if (previousSlot >= 0 && backIn-- <= 0) {
			InventoryUtil.selectSlot(previousSlot);
			previousSlot = -1;
		}
		if (style() != Style.Blatant || !autoHit.isOn() || mc.gui.screen() != null || player.getAttackStrengthScale(0.5f) < 0.9f) {
			return;
		}
		for (LivingEntity target : targets.inRange(player, range.getDouble())) {
			if (target.isBlocking() && InventoryUtil.findHotbar(CombatUtil::disablesShields) >= 0) {
				CombatUtil.silentRotate(RotationUtil.toward(player.getEyePosition(), target.getBoundingBox().getCenter()));
				CombatUtil.attack(target, true); // beforeAttack swaps the axe in
				return;
			}
		}
	}
}
