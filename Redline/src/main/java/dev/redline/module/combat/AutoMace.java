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
import dev.redline.event.Priority;
import dev.redline.rotation.AimPoint;
import dev.redline.rotation.Rotation;
import dev.redline.rotation.RotationUtil;
import dev.redline.util.KeyUtil;
import dev.redline.util.PacketOrder;
import dev.redline.util.SlotSwitch;
import net.minecraft.world.InteractionHand;
import dev.redline.util.Targets;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.damagesource.CombatRules;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.equipment.Equippable;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Mace swap: when you hit while falling far enough for a smash, the mace from your hotbar is selected
 * just before the hit (a number-key press), then your previous item comes back after {@code SwitchBack}
 * ticks. Lets you carry a sword and still land mace smashes.
 * <p>
 * {@code StunSlam}: if the target is blocking with a shield, your hit goes out with the axe (disabling the
 * shield for 5 s) and the mace smash follows right after the next movement packet, while you're still falling.
 * (Not in the same tick: a slot change after a hit in one tick is impossible for vanilla — PacketOrderE.)
 * <p>
 * {@code KillHit}: AutoMace clicks by itself, whatever the timing (charge, crit, your clicks), the moment a
 * mace hit would kill a target in reach: the damage is worked out like vanilla — the mace's damage scaled
 * by your charge, plus the smash bonus for how far you've fallen (4/block for 3 blocks, 2/block up to 8,
 * then 1/block, Density adds 0.5/block per level), minus armor and Resistance. Protection enchantments
 * aren't visible to the client, so {@code KillMargin} asks for extra.
 * <p>
 * {@code ElytraSwap}: a mace can't smash while you glide. Diving at a target with an elytra, a chestplate
 * from your hotbar is put on (right-click, which swaps it with the elytra) {@code SwapAhead} ticks before
 * you reach them — the glide stops, the fall keeps counting — then the mace hits and the elytra goes
 * back on ({@code Reglide} opens it again with a jump press).
 * <ul>
 *   <li><b>Ghost</b>: these hits only go out with your crosshair on the target. <b>Blatant</b>: the head
 *   turns silently to the target for them.</li>
 * </ul>
 * <p>
 * <b>Smash timing for the attack modules.</b> A smash only happens if the hit lands while you are
 * falling more than 1.5 blocks. KillAura, MultiAura and TriggerBot hit as soon as their cooldown is
 * charged, so on a jump they used to swing on the way UP — spending the cooldown on a weak normal hit,
 * so nothing was ready by the time you were falling fast enough. They now ask {@link #shouldHold}
 * first: while a smash is genuinely on its way they keep the hit (and let the cooldown charge), and
 * strike the moment {@code MinFall} is reached — which is exactly when this module swaps to the mace.
 */
public final class AutoMace extends Module {
	private enum Step { Idle, EquipChest, Hit, EquipElytra }

	private final NumberSetting minFall = number("MinFall", "Only swap when falling at least this far (smash needs > 1.5)", 2.0, 1.6, 20.0, 0.1);
	private final BoolSetting stunSlam = bool("StunSlam", "Against a shield: hit with your axe first (disables it), then smash with the mace next tick", true);

	// Switching (what you see in your hand)
	private final BoolSetting switchEarly = bool("SwitchEarly", "Falling toward a target: take the mace out before the hit, like pressing its key", true);
	private final NumberSetting earlyRange = when(switchEarly::isOn,
		number("EarlyRange", "SwitchEarly: when a target is within Reach + this, blocks", 3.0, 0.0, 10.0, 0.5));
	private final NumberSetting minSwitchDelay = number("MinSwitchDelay", "After taking an item out, wait at least this before clicking, ticks", 1, 0, 10, 1);
	private final NumberSetting maxSwitchDelay = number("MaxSwitchDelay", "... and at most this, ticks", 2, 0, 10, 1);
	private final BoolSetting switchBack = bool("SwitchBack", "Reselect your previous item afterwards", true);
	private final NumberSetting minSwitchBack = when(switchBack::isOn, number("MinSwitchBack", "Shortest wait before your item comes back, ticks", 4, 0, 40, 1));
	private final NumberSetting maxSwitchBack = when(switchBack::isOn, number("MaxSwitchBack", "Longest wait before your item comes back, ticks", 8, 0, 40, 1));
	private final BoolSetting silentSwitch = blatantOnly(bool("SilentSwitch",
		"Switch and switch back within one tick for its own actions (never visible)", false));

	// Its own hits
	private final BoolSetting killHit = bool("KillHit", "Hit on its own, any timing, whenever a mace hit would kill a target", false);
	private final NumberSetting killMargin = when(killHit::isOn,
		number("KillMargin", "Needed damage vs their health, % (above 100 covers Protection you can't see)", 115, 50, 300, 5));
	private final BoolSetting waitForCharge = when(killHit::isOn, bool("WaitForCharge",
		"Off: hit the moment the mace is out. On: if the switch lowered the charge, wait until the hit still kills", false));
	private final BoolSetting elytraSwap = bool("ElytraSwap", "Gliding at a target: chestplate on, smash, elytra back on", false);
	private final NumberSetting swapAhead = when(elytraSwap::isOn,
		number("SwapAhead", "Start the chestplate swap this many ticks before reaching the target (visible switches take a few)", 7, 1, 20, 1));
	private final NumberSetting swapTimeout = when(elytraSwap::isOn,
		number("SwapTimeout", "Elytra back on after this many ticks without a hit", 15, 3, 60, 1));
	private final BoolSetting reglide = when(elytraSwap::isOn, bool("Reglide", "Open the elytra again after the hit (a jump press)", true));
	private final NumberSetting reach = number("Reach", "KillHit/ElytraSwap: hit range, blocks (vanilla 3.00)", 3.0, 1.0, 6.0, 0.05);
	private final BoolSetting requireCrosshair = ghostOnly(bool("RequireCrosshair",
		"Its own hits only with your crosshair on the target (off: the head turns silently at TurnSpeed)", true));
	private final NumberSetting turnSpeed = when(() -> style() == Style.Blatant || !requireCrosshair.isOn(),
		number("TurnSpeed", "Smoothness: head turn per tick toward the target (server-side), degrees; 0 = instant", 35, 0, 180, 1));
	private final Targets targets = targets(true, true, false);

	/** StunSlam: the shield is down, smash this target with the mace next window (null = none). */
	private Entity slamTarget;

	private final SlotSwitch slots = new SlotSwitch();
	private Step step = Step.Idle;
	private LivingEntity stepTarget;
	/** Ticks left before the current step may click. */
	private int stepWait;
	/** ElytraSwap: the hotbar slot the elytra went to (-1 = not swapped), ticks since, and the jump press. */
	private int elytraSlot = -1;
	private int swappedFor;
	private int jumpHeld;
	/** KillHit: ticks until it may hit again (a hit target is immune for 10 ticks anyway). */
	private int killWait;

	public AutoMace() {
		super("AutoMace", "Mace swaps, kill hits, elytra-to-chestplate smashes", Category.Combat, Style.Ghost, Style.Blatant);
		on(AttackEvent.Pre.class, e -> beforeAttack(mc.player, e.target()));
		on(TickEvent.Pre.class, e -> {
			slots.tick();
			slamTick(mc.player);
			tickAuto(mc.player);
		});
		on(TickEvent.Post.class, e -> {
			if (jumpHeld > 0 && --jumpHeld == 0) {
				KeyUtil.restore(mc.options.keyJump);
			}
		});
	}

	@Override
	protected void onEnable() {
		slots.reset();
		step = Step.Idle;
		elytraSlot = -1;
		jumpHeld = 0;
	}

	@Override
	protected void onDisable() {
		if (elytraSlot >= 0 && mc.player != null) {
			CombatUtil.throwFromSlot(elytraSlot, null); // don't leave you without your elytra
		}
		elytraSlot = -1;
		slots.backNow();
		if (jumpHeld > 0) {
			jumpHeld = 0;
			KeyUtil.restore(mc.options.keyJump);
		}
	}

	private boolean silent() {
		return style() == Style.Blatant && silentSwitch.isOn();
	}

	private int switchDelay() {
		return random(minSwitchDelay.getInt(), maxSwitchDelay.getInt());
	}

	private static int random(int a, int b) {
		int lo = Math.min(a, b);
		int hi = Math.max(a, b);
		return lo == hi ? lo : java.util.concurrent.ThreadLocalRandom.current().nextInt(lo, hi + 1);
	}

	/** Your item comes back after MinSwitchBack–MaxSwitchBack ticks (or the mace stays, SwitchBack off). */
	private void release() {
		if (switchBack.isOn()) {
			slots.releaseAfter(minSwitchBack.getInt(), maxSwitchBack.getInt());
		} else {
			slots.reset();
		}
	}

	/** Takes {@code slot} out (visibly) and sets the wait before clicking with it. */
	private void takeOut(LocalPlayer player, int slot) {
		boolean already = player.getInventory().getSelectedSlot() == slot;
		slots.hold(slot);
		stepWait = already ? 0 : switchDelay();
	}

	// ---- KillHit / ElytraSwap / SwitchEarly ------------------------------------

	private void tickAuto(LocalPlayer player) {
		if (mc.gui.screen() != null) {
			return;
		}
		int mace = InventoryUtil.findHotbar(stack -> stack.is(Items.MACE));
		switch (step) {
			case Idle -> idle(player, mace);
			case EquipChest -> {
				if (--stepWait > 0) {
					return;
				}
				ItemStack held = player.getMainHandItem();
				Equippable equippable = held.get(DataComponents.EQUIPPABLE);
				if (equippable == null || equippable.slot() != EquipmentSlot.CHEST || held.has(DataComponents.GLIDER) || mace < 0) {
					step = Step.Idle; // you changed slots
					release();
					return;
				}
				elytraSlot = player.getInventory().getSelectedSlot(); // the elytra lands where the chestplate was
				mc.gameMode.useItem(player, InteractionHand.MAIN_HAND);
				takeOut(player, mace);
				step = Step.Hit;
			}
			case Hit -> tickHit(player, mace);
			case EquipElytra -> {
				if (--stepWait > 0) {
					return;
				}
				if (player.getMainHandItem().has(DataComponents.GLIDER) && !wearingElytra(player)) {
					mc.gameMode.useItem(player, InteractionHand.MAIN_HAND); // swaps back with the chestplate
					reopen(player);
				}
				step = Step.Idle;
				release();
			}
		}
	}

	private void idle(LocalPlayer player, int mace) {
		if (mace < 0 || smallJump(player)) {
			if (slots.holding() && player.onGround()) {
				release();
			}
			return; // a normal jump: AutoMace stays out of it entirely
		}
		if (elytraSwap.isOn() && player.isFallFlying() && wearingElytra(player)) {
			int chest = bestChestplate(player);
			if (chest >= 0 && targetAhead(player) != null) {
				swappedFor = 0;
				stepTarget = null;
				if (silent()) {
					CombatUtil.throwFromSlot(chest, null); // right-click equips it, the elytra lands in that slot
					elytraSlot = chest;
					step = Step.Hit;
				} else {
					takeOut(player, chest);
					step = Step.EquipChest;
				}
				return;
			}
		}
		if (killHit.isOn() && --killWait <= 0) {
			LivingEntity target = killable(player, mace);
			if (target != null) {
				stepTarget = target;
				swappedFor = 0;
				if (!silent()) {
					takeOut(player, mace);
				} else {
					stepWait = 0;
				}
				step = Step.Hit;
				tickHit(player, mace); // no wait needed if the mace is already out
				return;
			}
		}
		boolean holdingMace = player.getMainHandItem().is(Items.MACE);
		if (switchEarly.isOn() && !holdingMace && !player.onGround() && !player.isFallFlying()
			&& (smashComing(player) || player.fallDistance >= minFall.getDouble())
			&& !targets.inRange(player, reach.getDouble() + earlyRange.getDouble()).isEmpty()) {
			slots.hold(mace); // the mace is out before the hit, like a player pressing its key mid-jump
		}
		if (slots.holding() && player.onGround()) {
			release(); // landed without a hit
		}
	}

	/** Its own mace hit: turn (or wait for the crosshair), wait out the switch delay, click. */
	private void tickHit(LocalPlayer player, int mace) {
		swappedFor++;
		if (PacketOrder.hasPending()) {
			return; // the mace switch waits for the next packet window; don't ask (and restart the delay) again
		}
		boolean elytra = elytraSlot >= 0;
		if (mace < 0 || (elytra && (player.onGround() || swappedFor > swapTimeout.getInt())) || (!elytra && swappedFor > (waitForCharge.isOn() ? 50 : 20))) {
			finishHit(player);
			return;
		}
		LivingEntity target = elytra ? inReach(player) : stepTarget;
		if (target == null || !target.isAlive() || target.getBoundingBox().distanceToSqr(player.getEyePosition()) > (reach.getDouble() + 1) * (reach.getDouble() + 1)) {
			if (!elytra) {
				finishHit(player);
			}
			return;
		}
		// No aiming while still gliding: with an elytra the head's pitch steers the flight (server-side, and with
		// MoveFix client-side too), so a silent aim would bend the dive off the target.
		boolean aimed = !player.isFallFlying() && aim(player, target);
		if (stepWait > 0) {
			stepWait--;
			return;
		}
		if (!aimed || (elytra && (player.isFallFlying() || player.fallDistance <= 1.5))) {
			return;
		}
		if (!elytra && waitForCharge.isOn() && player.getMainHandItem().is(Items.MACE)
			&& maceDamage(player, player.getMainHandItem(), target, player.getAttackStrengthScale(0.5f)) < needed(target)) {
			return;
		}
		if (silent()) {
			int previous = player.getInventory().getSelectedSlot();
			InventoryUtil.selectSlot(mace);
			CombatUtil.attack(target, true);
			InventoryUtil.selectSlot(previous);
		} else {
			if (!player.getMainHandItem().is(Items.MACE)) {
				takeOut(player, mace); // you switched away: take it out again
				return;
			}
			CombatUtil.attack(target, true);
		}
		killWait = 10;
		finishHit(player);
	}

	/** Head on the target? Crosshair (Ghost default), or a silent turn at TurnSpeed. */
	private boolean aim(LocalPlayer player, LivingEntity target) {
		if (style() == Style.Ghost && requireCrosshair.isOn()) {
			return mc.hitResult instanceof EntityHitResult hit && hit.getEntity() == target;
		}
		Vec3 eye = player.getEyePosition();
		Rotation from = Redline.rotations().serverRotation();
		Rotation goal = RotationUtil.toward(eye, AimPoint.Nearest.on(target.getBoundingBox(), eye, from, 0.1));
		Rotation head = turnSpeed.getInt() == 0 ? goal : RotationUtil.snapToMouseGrid(from, RotationUtil.step(from, goal, turnSpeed.getFloat()));
		Redline.rotations().request(head, Priority.HIGHEST);
		return RotationUtil.hits(eye, head, target.getBoundingBox(), reach.getDouble());
	}

	private void finishHit(LocalPlayer player) {
		stepTarget = null;
		if (elytraSlot < 0) {
			step = Step.Idle;
			if (!silent()) {
				release();
			}
			return;
		}
		int slot = elytraSlot;
		elytraSlot = -1;
		if (!player.getInventory().getItem(slot).has(DataComponents.GLIDER) || wearingElytra(player)) {
			step = Step.Idle;
			release();
			return; // it moved, or it's already on
		}
		if (silent()) {
			CombatUtil.throwFromSlot(slot, null); // right-click: the elytra swaps back with the chestplate
			reopen(player);
			step = Step.Idle;
		} else {
			takeOut(player, slot);
			step = Step.EquipElytra;
		}
	}

	private void reopen(LocalPlayer player) {
		if (reglide.isOn() && !player.onGround()) {
			mc.options.keyJump.setDown(true); // a fresh jump press in the air opens it
			jumpHeld = 2;
		}
	}

	private double needed(LivingEntity target) {
		return (target.getHealth() + target.getAbsorptionAmount()) * killMargin.getDouble() / 100;
	}

	/** A target in reach that a mace hit right now would kill, or null. */
	private LivingEntity killable(LocalPlayer player, int mace) {
		ItemStack stack = player.getInventory().getItem(mace);
		for (LivingEntity target : targets.inRange(player, reach.getDouble())) {
			if (!player.hasLineOfSight(target)) {
				continue;
			}
			if (maceDamage(player, stack, target, player.getAttackStrengthScale(0.5f)) >= needed(target)) {
				return target;
			}
		}
		return null;
	}

	/** The closest target in reach with line of sight. */
	private LivingEntity inReach(LocalPlayer player) {
		Vec3 eye = player.getEyePosition();
		return targets.inRange(player, reach.getDouble()).stream().filter(player::hasLineOfSight)
			.min(java.util.Comparator.comparingDouble(e -> e.getBoundingBox().distanceToSqr(eye))).orElse(null);
	}

	/** A target you'll reach within SwapAhead ticks at your current glide velocity. */
	private LivingEntity targetAhead(LocalPlayer player) {
		Vec3 eye = player.getEyePosition();
		Vec3 velocity = player.getDeltaMovement();
		if (velocity.y >= 0) {
			return null; // climbing: no fall to smash with
		}
		double search = reach.getDouble() + velocity.length() * swapAhead.getInt() + 2;
		for (LivingEntity target : targets.inRange(player, search)) {
			for (int t = 0; t <= swapAhead.getInt(); t++) {
				Vec3 at = eye.add(velocity.scale(t));
				Vec3 targetAt = target.position().add(target.getDeltaMovement().scale(t)).subtract(target.position());
				if (target.getBoundingBox().move(targetAt).distanceToSqr(at) <= reach.getDouble() * reach.getDouble()) {
					return target;
				}
			}
		}
		return null;
	}

	/**
	 * Vanilla's damage for a mace hit now: the mace's attack damage scaled by your charge
	 * (0.2 + 0.8·charge²), plus the smash bonus if you're falling more than 1.5 blocks (not gliding),
	 * then armor/toughness and Resistance.
	 */
	private float maceDamage(LocalPlayer player, ItemStack mace, LivingEntity target, float charge) {
		ItemAttributeModifiers modifiers = mace.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY);
		double base = modifiers.compute(Attributes.ATTACK_DAMAGE, player.getAttributeBaseValue(Attributes.ATTACK_DAMAGE), EquipmentSlot.MAINHAND);
		double damage = base * (0.2 + charge * charge * 0.8);
		double fall = player.fallDistance;
		if (fall > 1.5 && !player.isFallFlying()) {
			double bonus = fall <= 3 ? 4 * fall : fall <= 8 ? 12 + 2 * (fall - 3) : 22 + (fall - 8);
			bonus += CombatUtil.enchantmentLevel(Enchantments.DENSITY, mace) * 0.5 * fall;
			damage += bonus;
		}
		DamageSource source = player.damageSources().playerAttack(player);
		float afterArmor = CombatRules.getDamageAfterAbsorb(target, (float) damage, source, target.getArmorValue(),
			(float) target.getAttributeValue(Attributes.ARMOR_TOUGHNESS));
		MobEffectInstance resistance = target.getEffect(MobEffects.RESISTANCE);
		if (resistance != null) {
			afterArmor *= Math.max(0f, 1f - (resistance.getAmplifier() + 1) * 0.2f);
		}
		return afterArmor;
	}

	private static boolean wearingElytra(LocalPlayer player) {
		return player.getItemBySlot(EquipmentSlot.CHEST).has(DataComponents.GLIDER);
	}

	/** The hotbar chestplate with the most armor, or -1. */
	private static int bestChestplate(LocalPlayer player) {
		int best = -1;
		double bestArmor = -1;
		for (int i = 0; i < 9; i++) {
			ItemStack stack = player.getInventory().getItem(i);
			Equippable equippable = stack.get(DataComponents.EQUIPPABLE);
			if (equippable == null || equippable.slot() != EquipmentSlot.CHEST || stack.has(DataComponents.GLIDER)) {
				continue;
			}
			double armor = stack.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY)
				.compute(Attributes.ARMOR, 0, EquipmentSlot.CHEST);
			if (armor > bestArmor) {
				best = i;
				bestArmor = armor;
			}
		}
		return best;
	}

	private void beforeAttack(LocalPlayer player, Entity target) {
		if (player.fallDistance < minFall.getDouble() || player.isFallFlying() || smallJump(player)) {
			return;
		}
		int mace = InventoryUtil.findHotbar(stack -> stack.is(Items.MACE));
		if (mace < 0) {
			return;
		}
		boolean slam = stunSlam.isOn() && AutoStun.isBlocking(target);
		int axe = slam ? InventoryUtil.findHotbar(CombatUtil::disablesShields) : -1;
		if (axe >= 0) {
			// This hit becomes the axe stun; the smash follows next window (see slamTick).
			slots.hold(axe);
			slamTarget = target;
			return;
		}
		if (player.getMainHandItem().is(Items.MACE)) {
			if (step == Step.Idle && slots.active()) {
				release(); // SwitchEarly's mace just landed its hit
			}
			return;
		}
		slots.hold(mace); // the attack in progress becomes the smash (switch first, then the hit: vanilla order)
		if (step == Step.Idle) {
			release();
		}
	}

	/** StunSlam, part two: the mace smash, first thing in the window after the axe hit. */
	private void slamTick(LocalPlayer player) {
		Entity target = slamTarget;
		if (target == null) {
			return;
		}
		slamTarget = null;
		int mace = InventoryUtil.findHotbar(stack -> stack.is(Items.MACE));
		if (mace < 0 || !target.isAlive() || player.onGround() || player.fallDistance < minFall.getDouble()
			|| target.getBoundingBox().distanceToSqr(player.getEyePosition()) > reach.getDouble() * reach.getDouble()) {
			release();
			return;
		}
		slots.hold(mace);
		if (player.getMainHandItem().is(Items.MACE)) {
			CombatUtil.attack(target, true);
		}
		release();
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

	/**
	 * In the air on a fall that won't reach {@code MinFall} — an ordinary jump (peaks around 1.25 blocks) or a
	 * small drop. AutoMace ignores these completely: no swaps, no KillHit.
	 */
	private boolean smallJump(LocalPlayer player) {
		if (player.onGround() || player.isFallFlying() || player.isInWater() || player.isInLava()
			|| player.onClimbable() || player.isPassenger() || player.getAbilities().flying) {
			return false;
		}
		double need = minFall.getDouble();
		return player.fallDistance < need && expectedFall(player) < need;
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
		return minFall.display() + (killHit.isOn() ? " · kill" : "") + (elytraSwap.isOn() ? " · elytra" : "");
	}
}
