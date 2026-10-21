package dev.redline.module.combat;

import com.mojang.blaze3d.platform.InputConstants;
import dev.redline.Redline;
import dev.redline.event.events.KeyInputEvent;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.rotation.Rotation;
import dev.redline.rotation.RotationUtil;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.KeySetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.CombatUtil;
import dev.redline.util.InventoryUtil;
import dev.redline.util.PacketOrder;
import dev.redline.util.SlotSwitch;
import dev.redline.util.Targets;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.PiercingWeapon;
import net.minecraft.world.phys.HitResult;

import java.util.List;

/**
 * Lunges by attribute swapping — a real, learnable vanilla technique. The server refreshes your attack
 * speed from your gear only once per tick, so when the Lunge spear is selected, jabbed and deselected
 * within one tick, the jab's cooldown check uses the item you were holding (the "carrier") while the
 * spear's Lunge still launches you. Keep a sword in hand and lunge again as soon as its cooldown allows;
 * an empty hand or food lunges fastest, a mace slowest.
 * <ul>
 *   <li>{@code Trigger} Click: a left click at air (no entity or block in reach) lunges instead of
 *   swinging; hits and mining stay normal. Key: {@code LungeKey} lunges, hold it to keep lunging.</li>
 *   <li><b>Ghost</b>: you lunge where you look — the same packets as doing the swap by hand.</li>
 *   <li><b>Blatant</b>: {@code Direction} can aim the lunge at or away from the nearest target; the head
 *   turns there silently first, since the server launches you along the rotation it already has.</li>
 * </ul>
 * Lunge's own rules apply: food above 6 (or creative), not gliding, swimming or riding.
 */
public final class AutoLunge extends Module {
	public enum Trigger { Click, Key }

	public enum Direction { View, ToTarget, AwayFromTarget }

	public enum Swap { Visible, Attribute }

	private final EnumSetting<Trigger> trigger = choice("Trigger", "Click: left-click at air. Key: the LungeKey", Trigger.Click);
	private final KeySetting lungeKey = when(() -> trigger.is(Trigger.Key), add(new KeySetting("LungeKey", "Key that lunges (hold to keep lunging)", InputConstants.UNKNOWN)));
	private final EnumSetting<Direction> direction = blatantOnly(choice("Direction", "Where to lunge: where you look, at the nearest target, or away from it", Direction.View));
	private final NumberSetting range = blatantOnly(when(() -> !direction.is(Direction.View),
		number("Range", "Targets within this distance pick the direction, blocks", 8.0, 1.0, 16.0, 0.1)));
	private final NumberSetting aimTolerance = blatantOnly(when(() -> !direction.is(Direction.View),
		number("AimTolerance", "Lunge once the server's yaw is this close to the direction, degrees", 10, 1, 45, 1)));
	private final NumberSetting aimTimeout = blatantOnly(when(() -> !direction.is(Direction.View),
		number("AimTimeout", "Give up a lunge if the head isn't turned in time, ticks", 6, 1, 40, 1)));
	private final EnumSetting<Swap> swap = choice("Swap", "Visible: the spear shows in your hand for a moment. Attribute: only the server sees it, your hand stays", Swap.Visible);
	private final NumberSetting minSwitchBack = when(() -> swap.is(Swap.Visible), number("MinSwitchBack", "Visible: shortest time the spear stays out, ticks (1 = the shortest possible)", 1, 1, 10, 1));
	private final NumberSetting maxSwitchBack = when(() -> swap.is(Swap.Visible), number("MaxSwitchBack", "Visible: longest time the spear stays out, ticks", 1, 1, 10, 1));
	private final Targets targets = targets(true, false, false);

	private final SlotSwitch slots = new SlotSwitch();
	private boolean attackWasDown;
	private boolean keyHeld;
	/** Blatant aiming: ticks left to finish turning toward the lunge direction. */
	private int pending;

	public AutoLunge() {
		super("AutoLunge", "Lunges by attribute swapping to your spear", Category.Combat, Style.Ghost, Style.Blatant);
		targets.settings().forEach(s -> s.visibleWhen(() -> style() == Style.Blatant && !direction.is(Direction.View)));
		on(KeyInputEvent.class, e -> {
			if (lungeKey.isBound() && lungeKey.matches(e.key()) && e.action() != InputConstants.REPEAT) {
				keyHeld = e.isPress() && !e.screenOpen();
			}
		});
		on(TickEvent.Pre.class, e -> {
			slots.tick();
			tick(mc.player);
		});
	}

	@Override
	protected void onEnable() {
		keyHeld = false;
		pending = 0;
		slots.reset();
	}

	@Override
	protected void onDisable() {
		slots.backNow();
	}

	private void tick(LocalPlayer player) {
		boolean wanted = trigger.is(Trigger.Key) ? keyHeld : clickedAtAir();
		if (!wanted && pending <= 0) {
			return;
		}
		if (mc.gui.screen() != null || !CombatUtil.canLunge(player)) {
			pending = 0;
			return;
		}
		int spear = InventoryUtil.findHotbar(stack -> CombatUtil.lungeLevel(stack) > 0);
		if (spear < 0) {
			pending = 0;
			return;
		}
		// The server's check, with the carrier's attack speed: not charged enough yet → try again next tick.
		if (player.cannotAttackWithItem(player.getInventory().getItem(spear), 5)) {
			return;
		}
		if (wanted && trigger.is(Trigger.Click)) {
			while (mc.options.keyAttack.consumeClick()) {
				// this click is the lunge, not a swing
			}
		}

		Rotation aim = style() == Style.Blatant ? lungeDirection(player) : null;
		if (aim != null) {
			CombatUtil.silentRotate(aim);
			if (wanted) {
				pending = aimTimeout.getInt();
			}
			Rotation server = Redline.rotations().serverRotation();
			if (RotationUtil.angle(new Rotation(server.yaw(), 0), aim) > aimTolerance.getDouble()) {
				pending--;
				return;
			}
		}
		lunge(player, spear, aim);
		pending = 0;
	}

	/** A fresh left click at air: no entity or block under the crosshair within reach. */
	private boolean clickedAtAir() {
		boolean down = mc.options.keyAttack.isDown();
		boolean clicked = down && !attackWasDown;
		attackWasDown = down;
		return clicked && (mc.hitResult == null || mc.hitResult.getType() == HitResult.Type.MISS);
	}

	/**
	 * The jab with the spear's attributes. Visible (default): the spear is selected for the jab and your item
	 * returns {@code MinSwitchBack}–{@code MaxSwitchBack} ticks later (1 = shown for one tick, the shortest
	 * there is — the switch back can't share the jab's tick, vanilla never sends a slot change after a click
	 * in the same tick, which PacketOrderE flags). Attribute: only the server is told "spear" and your hand
	 * never changes; its "back" packet goes out first thing next tick. Either way, if a click already went out
	 * this tick the lunge waits for the next one.
	 */
	private void lunge(LocalPlayer player, int spear, Rotation aim) {
		int own = player.getInventory().getSelectedSlot();
		boolean visible = swap.is(Swap.Visible);
		if (own != spear) {
			if (visible) {
				if (PacketOrder.slotChangeWouldConflict()) {
					return;
				}
				slots.hold(spear);
			} else if (!PacketOrder.beginAttributeSwap(spear)) {
				return;
			}
		}
		ItemStack held = player.getInventory().getItem(spear);
		PiercingWeapon weapon = held.get(DataComponents.PIERCING_WEAPON);
		if (weapon != null) {
			if (aim == null) {
				mc.gameMode.piercingAttack(held.getAttackAnimation(), weapon);
			} else {
				CombatUtil.withRotation(aim, () -> {
					mc.gameMode.piercingAttack(held.getAttackAnimation(), weapon);
					return null;
				});
			}
		}
		if (visible && own != spear) {
			slots.releaseAfter(minSwitchBack.getInt(), maxSwitchBack.getInt());
		}
	}

	/** Blatant: the flat rotation toward (or away from) the nearest target, or null to lunge where you look. */
	private Rotation lungeDirection(LocalPlayer player) {
		if (direction.is(Direction.View)) {
			return null;
		}
		List<LivingEntity> found = targets.inRange(player, range.getDouble());
		if (found.isEmpty()) {
			return null;
		}
		Rotation toward = RotationUtil.toward(player.getEyePosition(), found.getFirst().getBoundingBox().getCenter());
		float yaw = direction.is(Direction.ToTarget) ? toward.yaw() : toward.yaw() + 180f;
		return new Rotation(yaw, 0);
	}

	@Override
	public String hudInfo() {
		return trigger.is(Trigger.Key) ? (lungeKey.isBound() ? lungeKey.display() : "no key") : "Click";
	}
}
