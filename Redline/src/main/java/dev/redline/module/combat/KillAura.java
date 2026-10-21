package dev.redline.module.combat;

import dev.redline.Redline;
import dev.redline.event.Priority;
import dev.redline.event.events.RenderWorldEvent;
import dev.redline.event.events.TickEvent;
import dev.redline.event.events.UseItemEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.rotation.AimPoint;
import dev.redline.rotation.Rotation;
import dev.redline.rotation.RotationUtil;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.CombatUtil;
import dev.redline.util.CritTiming;
import dev.redline.ui.Theme;
import dev.redline.util.PacketUtil;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.network.protocol.game.ServerboundPunchPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Attacks nearby entities automatically.
 * <ul>
 *   <li><b>Ghost</b>: only targets inside your field of view; the server-side head turns at a human pace
 *   ({@code AimSpeed}, on the mouse grid) while your camera stays yours, and it only attacks once that
 *   rotation points at the target within vanilla reach, with line of sight.</li>
 *   <li><b>Blatant</b>: 360°, silent rotations (or none), instant snaps, through walls, and a choice of
 *   attacking before or after the tick's movement packet.</li>
 * </ul>
 * Timing: {@code MinDelay}–{@code MaxDelay} adds a random wait (re-rolled every hit) once the attack is
 * ready, so hits never land on a fixed rhythm. {@code Mace} ignores the attack cooldown while you fall
 * (a smash doesn't need it) and paces hits by its own, shorter delay.
 * <p>
 * {@code ThrowTurn}: when you throw a pearl or wind charge while the aura holds your head on a target,
 * the throw waits until the head has turned to where you're looking, then goes out and the aura turns
 * back — instead of the server seeing your head snap to the throw and back in one tick.
 * <p>
 * Each attack reproduces a 26.3 vanilla click: {@code ServerboundAttackPacket}, then
 * {@code ServerboundPunchPacket} (the swing itself is client-side only now).
 */
public final class KillAura extends Module {
	public enum Timing { Cooldown, CPS }

	public enum Rotations { Silent, None }

	public enum Sort { Distance, Health, Angle }

	public enum Phase { Pre, Post }

	// Targeting
	private final NumberSetting range = number("Range", "Targeting range, eyes to closest hitbox point (vanilla 3.00)", 3.00, 0.00, 8.00, 0.01);
	private final EnumSetting<Sort> sort = choice("Sort", "Which target to pick when several are in range", Sort.Distance);
	private final BoolSetting players = bool("Players", "Target players", true);
	private final BoolSetting hostiles = bool("Hostiles", "Target hostile mobs", true);
	private final BoolSetting passives = bool("Passives", "Target animals, villagers and other non-hostile mobs", false);
	private final BoolSetting invisibles = bool("Invisibles", "Target invisible entities", false);
	private final BoolSetting teammates = bool("Teammates", "Target players on your scoreboard team", false);

	// Timing
	private final EnumSetting<Timing> timing = choice("Timing", "Cooldown: wait for attack strength. CPS: click rate", Timing.Cooldown);
	private final NumberSetting cooldown = when(() -> timing.is(Timing.Cooldown),
		number("Cooldown", "Attack strength required (1.00 = full)", 1.00, 0.00, 1.00, 0.01));
	private final NumberSetting minCps = when(() -> timing.is(Timing.CPS),
		number("MinCPS", "Lowest clicks per second (randomized per click)", 8.0, 0.1, 40.0, 0.1));
	private final NumberSetting maxCps = when(() -> timing.is(Timing.CPS),
		number("MaxCPS", "Highest clicks per second", 12.0, 0.1, 40.0, 0.1));
	private final NumberSetting minDelay = when(() -> timing.is(Timing.Cooldown),
		number("MinDelay", "Shortest random wait after the attack is ready, ms (re-rolled every hit)", 0, 0, 100, 5));
	private final NumberSetting maxDelay = when(() -> timing.is(Timing.Cooldown),
		number("MaxDelay", "Longest random wait after the attack is ready, ms", 50, 0, 100, 5));
	private final EnumSetting<CritTiming> critTiming = choice("CritTiming", CritTiming.DESCRIPTION, CritTiming.Off);
	private final BoolSetting mace = bool("Mace", "Ignore the attack cooldown while falling, pace hits by MaceMin/MaxDelay", false);
	private final NumberSetting maceMinDelay = when(mace::isOn, number("MaceMinDelay", "Mace: shortest wait between hits, ms", 0, 0, 40, 5));
	private final NumberSetting maceMaxDelay = when(mace::isOn, number("MaceMaxDelay", "Mace: longest wait between hits, ms", 40, 0, 40, 5));
	private final NumberSetting maceMinFall = when(mace::isOn, number("MaceMinFall", "Mace: only after falling this far, blocks (a smash needs more than 1.5)", 1.5, 0.0, 20.0, 0.5));
	private final BoolSetting maceOncePerFall = when(mace::isOn, bool("MaceOncePerFall", "Mace: one hit per fall (only the first one smashes)", true));
	private final BoolSetting maceOnly = when(mace::isOn, bool("MaceOnly", "Mace: only with a mace in hand", true));

	// Throwing while the aura aims
	private final BoolSetting throwTurn = bool("ThrowTurn", "Pearls/wind charges you throw wait until your head turned to where you look, then the aura turns back", true);
	private final NumberSetting throwTurnSpeed = when(throwTurn::isOn,
		number("ThrowTurnSpeed", "Head turn per tick toward your view before the throw (server-side), degrees", 45, 5, 180, 1));
	private final NumberSetting throwTolerance = when(throwTurn::isOn,
		number("ThrowTolerance", "Throw once the head is this close to your view, degrees", 3.0, 0.5, 20.0, 0.5));
	private final BoolSetting throwAll = when(throwTurn::isOn,
		bool("ThrowAll", "Also snowballs, eggs, splash potions and XP bottles, not just pearls and wind charges", false));

	// Ghost
	private final NumberSetting fov = ghostOnly(number("FOV", "Only target entities within this view cone, degrees", 70, 1, 360, 1));
	private final NumberSetting aimSpeed = ghostOnly(number("AimSpeed", "Max head turn per tick per axis (server-side), degrees", 6.0, 0.5, 90.0, 0.5));

	// Blatant
	private final EnumSetting<Rotations> rotations = blatantOnly(choice("Rotations",
		"Silent: the server and your model aim, your camera doesn't. None: no aiming", Rotations.Silent));
	private final NumberSetting turnSpeed = blatantOnly(number("TurnSpeed", "Max degrees per tick per axis (0 = instant snap)", 0, 0, 180, 1));
	private final BoolSetting mouseGrid = blatantOnly(bool("MouseGrid", "Snap rotation changes to your sensitivity's mouse step", true));
	private final EnumSetting<AimPoint> aimPoint = choice("AimPoint",
		"Where on the hitbox to aim (Best: the spot closest to the current aim, the smallest turn)", AimPoint.Nearest);
	private final NumberSetting aimMargin = number("AimMargin", "Aim this far inside the hitbox edge, blocks", 0.10, 0.00, 0.40, 0.01);
	private final BoolSetting requireAim = blatantOnly(bool("RequireAim",
		"Only attack when the rotation the server has actually points at the target", true));
	private final BoolSetting throughWalls = blatantOnly(bool("ThroughWalls", "Target entities without line of sight", false));
	private final EnumSetting<Phase> phase = blatantOnly(choice("Phase",
		"Pre: vanilla order, before this tick's movement packet. Post: right after it", Phase.Pre));

	// Feedback
	private final BoolSetting swing = bool("Swing", "Play the swing animation (client-side only)", true);
	private final BoolSetting punch = bool("Punch", "Send the punch packet vanilla sends with every click (off = no-swing test)", true);
	private final BoolSetting targetBox = bool("TargetBox", "Outline the current target", true);

	private LivingEntity target;
	/** The rotation going out with this tick's movement packet (null = not aiming). */
	private Rotation aim;
	private double clickBudget;
	private double clickInterval;
	/** Cooldown timing: when the attack became ready (0 = not yet), and the random wait for this hit. */
	private long readySince;
	private long extraDelay;
	/** Mace: when the next hit may go out, and whether this fall already had its hit. */
	private long maceNextAt;
	private boolean maceHitThisFall;
	/** A throw of yours the aura is turning for: the hotbar slot, and ticks waited. */
	private int throwSlot = -1;
	private int throwAge;

	public KillAura() {
		super("KillAura", "Automatically attacks entities in range", Category.Combat, Style.Ghost, Style.Blatant);
		on(TickEvent.Pre.class, e -> onTickStart(), Priority.HIGH);
		on(TickEvent.Post.class, e -> {
			if (isBlatant() && phase.is(Phase.Post)) {
				tryAttack();
			}
		});
		on(RenderWorldEvent.class, e -> drawTarget());
		on(UseItemEvent.class, this::onUseItem);
	}

	@Override
	protected void onEnable() {
		target = null;
		clickBudget = 0;
		clickInterval = nextClickInterval();
		readySince = 0;
		extraDelay = nextExtraDelay();
		maceNextAt = 0;
		maceHitThisFall = false;
		throwSlot = -1;
	}

	private boolean isBlatant() {
		return style() == Style.Blatant;
	}

	private void onTickStart() {
		LocalPlayer player = mc.player;
		aim = null;
		if (player.onGround()) {
			maceHitThisFall = false;
		}
		if (throwSlot >= 0) {
			turnAndThrow(player);
			return; // no aiming or attacking while turning for a throw
		}
		target = findTarget(player);
		if (target == null) {
			clickBudget = 0;
			return;
		}

		if (isBlatant()) {
			aimBlatant(player, target);
		} else {
			aimGhost(player, target);
		}
		if (!isBlatant() || phase.is(Phase.Pre)) {
			tryAttack();
		}
	}

	// ---- targeting ----------------------------------------------------------

	private LivingEntity findTarget(LocalPlayer player) {
		Vec3 eye = player.getEyePosition();
		Rotation view = new Rotation(player.getYRot(), player.getXRot());
		LivingEntity best = null;
		double bestScore = Double.MAX_VALUE;

		for (Entity entity : mc.level.entitiesForRendering()) {
			if (!(entity instanceof LivingEntity living) || !isValid(player, living, eye, view)) {
				continue;
			}
			double score = switch (sort.get()) {
				case Distance -> living.getBoundingBox().distanceToSqr(eye);
				case Health -> living.getHealth();
				case Angle -> RotationUtil.angle(view, RotationUtil.toward(eye, living.getBoundingBox().getCenter()));
			};
			if (score < bestScore) {
				bestScore = score;
				best = living;
			}
		}
		return best;
	}

	private boolean isValid(LocalPlayer player, LivingEntity entity, Vec3 eye, Rotation view) {
		if (entity == player || !entity.isAlive() || entity instanceof ArmorStand) {
			return false;
		}
		if (entity.getBoundingBox().distanceToSqr(eye) > range.getDouble() * range.getDouble()) {
			return false;
		}
		if (entity.isInvisible() && !invisibles.isOn()) {
			return false;
		}
		if (entity instanceof Player) {
			if (!players.isOn() || (!teammates.isOn() && player.isAlliedTo(entity)) || AntiBot.isBot(entity)) {
				return false;
			}
		} else if (entity instanceof Enemy ? !hostiles.isOn() : !passives.isOn()) {
			return false;
		}
		// FOV 360 means all around: angle() mixes yaw and pitch, so a target right behind you measures over 180.
		if (!isBlatant() && fov.getDouble() < 360 && RotationUtil.angle(view, RotationUtil.toward(eye, entity.getBoundingBox().getCenter())) > fov.getDouble() / 2) {
			return false;
		}
		return (isBlatant() && throughWalls.isOn()) || player.hasLineOfSight(entity);
	}

	// ---- aiming -------------------------------------------------------------

	/** Silent, mouse-like turn toward the target: speed-limited, on the sensitivity grid. */
	private void aimGhost(LocalPlayer player, LivingEntity target) {
		Vec3 eye = player.getEyePosition();
		Rotation goal = RotationUtil.toward(eye, aimPoint.get().on(target.getBoundingBox(), eye, Redline.rotations().serverRotation(), aimMargin.getDouble()));
		aim = CombatUtil.silentTurn(goal, aimSpeed.getFloat());
	}

	private void aimBlatant(LocalPlayer player, LivingEntity target) {
		if (rotations.is(Rotations.None)) {
			return;
		}

		Vec3 eye = player.getEyePosition();
		Rotation from = Redline.rotations().serverRotation();
		Rotation goal = RotationUtil.toward(eye, aimPoint(target.getBoundingBox(), eye));
		Rotation next = RotationUtil.step(from, goal, turnSpeed.getFloat());
		if (mouseGrid.isOn()) {
			next = RotationUtil.snapToMouseGrid(from, next);
		}

		Redline.rotations().request(next, Priority.HIGH);
		aim = next;
	}

	private Vec3 aimPoint(AABB box, Vec3 eye) {
		return aimPoint.get().on(box, eye, Redline.rotations().serverRotation(), aimMargin.getDouble());
	}

	// ---- attacking ----------------------------------------------------------

	private void tryAttack() {
		LocalPlayer player = mc.player;
		if (target == null || !target.isAlive() || player.isUsingItem() || !canHit(player, target)) {
			return;
		}
		if (AutoMace.shouldHold(player)) {
			// A mace smash is on its way: hold the hit (the cooldown keeps charging meanwhile). In CPS
			// mode, stop banking clicks too — otherwise releasing would fire the whole backlog at once
			// instead of one clean smash.
			clickBudget = Math.min(clickBudget, clickInterval);
			return;
		}

		long now = System.currentTimeMillis();
		if (!maceActive(player) && !critTiming.get().allows(player)) {
			// On the way up: hold the hit for the fall (a crit). In CPS mode, don't bank clicks meanwhile —
			// releasing would fire the backlog at once.
			clickBudget = Math.min(clickBudget, clickInterval);
			return;
		}
		if (maceActive(player)) {
			if (now >= maceNextAt) {
				attack(player, target);
				maceHitThisFall = true;
				maceNextAt = now + random(maceMinDelay.getInt(), maceMaxDelay.getInt());
			}
			return;
		}

		if (timing.is(Timing.Cooldown)) {
			if (player.getAttackStrengthScale(0.5f) < cooldown.getFloat()) {
				readySince = 0;
				return;
			}
			if (readySince == 0) {
				readySince = now;
			}
			if (now - readySince >= extraDelay) {
				attack(player, target);
				readySince = 0;
				extraDelay = nextExtraDelay();
			}
			return;
		}

		// CPS: accumulate ticks, click whenever a (randomized) interval has elapsed.
		clickBudget += 1;
		int clicks = 0;
		while (clickBudget >= clickInterval && clicks < 10 && target.isAlive()) {
			attack(player, target);
			clickBudget -= clickInterval;
			clickInterval = nextClickInterval();
			clicks++;
		}
	}

	private boolean canHit(LocalPlayer player, LivingEntity target) {
		Vec3 eye = player.getEyePosition();
		if (!isBlatant()) {
			// What a click along the silent rotation would hit: vanilla reach, hitbox, no walls.
			return aim != null && player.hasLineOfSight(target)
				&& RotationUtil.hits(eye, aim, target.getBoundingBox(), player.entityInteractionRange());
		}

		AABB box = target.getBoundingBox();
		if (box.distanceToSqr(eye) > range.getDouble() * range.getDouble()) {
			return false;
		}
		if (!requireAim.isOn() || rotations.is(Rotations.None)) {
			return true;
		}
		return aim != null && RotationUtil.hits(eye, aim, box, range.getDouble());
	}

	private void attack(LocalPlayer player, LivingEntity target) {
		mc.gameMode.attack(player, target);
		if (swing.isOn()) {
			player.swing(InteractionHand.MAIN_HAND, player.getMainHandItem().getAttackAnimation(), false);
		}
		if (punch.isOn()) {
			PacketUtil.send(ServerboundPunchPacket.INSTANCE);
		}
	}

	/** Mace hits go out now: falling far enough with a mace, and this fall's hit not used yet. */
	private boolean maceActive(LocalPlayer player) {
		return mace.isOn() && !player.onGround() && player.getDeltaMovement().y < 0
			&& player.fallDistance >= maceMinFall.getDouble()
			&& (!maceOncePerFall.isOn() || !maceHitThisFall)
			&& (!maceOnly.isOn() || player.getMainHandItem().is(Items.MACE));
	}

	private long nextExtraDelay() {
		return random(minDelay.getInt(), maxDelay.getInt());
	}

	private static long random(int a, int b) {
		int lo = Math.min(a, b);
		int hi = Math.max(a, b);
		return lo == hi ? lo : ThreadLocalRandom.current().nextInt(lo, hi + 1);
	}

	// ---- throwing while aiming ------------------------------------------------

	/** Your right click: if it throws while the head is turned away from your view, hold it and turn first. */
	private void onUseItem(UseItemEvent event) {
		LocalPlayer player = mc.player;
		if (event.isCancelled() || !throwTurn.isOn() || player == null || mc.gui.screen() != null) {
			return;
		}
		if (throwSlot >= 0) {
			event.cancel(); // already turning for one
			return;
		}
		ItemStack held = player.getMainHandItem();
		int slot = player.getInventory().getSelectedSlot();
		if (!throwable(held) || player.getCooldowns().isOnCooldown(held)) {
			return;
		}
		Rotation camera = new Rotation(player.getYRot(), player.getXRot());
		if (RotationUtil.angle(Redline.rotations().serverRotation(), camera) <= throwTolerance.getDouble()) {
			return; // already looking there: a normal throw
		}
		event.cancel();
		throwSlot = slot;
		throwAge = 0;
	}

	private boolean throwable(ItemStack stack) {
		if (stack.is(Items.ENDER_PEARL) || stack.is(Items.WIND_CHARGE)) {
			return true;
		}
		return throwAll.isOn() && (stack.is(Items.SNOWBALL) || stack.is(Items.EGG) || stack.is(Items.BLUE_EGG) || stack.is(Items.BROWN_EGG)
			|| stack.is(Items.SPLASH_POTION) || stack.is(Items.LINGERING_POTION) || stack.is(Items.EXPERIENCE_BOTTLE));
	}

	/** Turns the head toward your view; throws once it's there. Gives up after 2 s (e.g. the item is gone). */
	private void turnAndThrow(LocalPlayer player) {
		if (++throwAge > 40 || !throwable(player.getInventory().getItem(throwSlot))) {
			throwSlot = -1;
			return;
		}
		Rotation camera = new Rotation(player.getYRot(), player.getXRot());
		Rotation head = CombatUtil.silentTurn(camera, throwTurnSpeed.getFloat());
		if (RotationUtil.angle(head, camera) <= throwTolerance.getDouble()) {
			CombatUtil.throwFromSlot(throwSlot, head);
			throwSlot = -1;
		}
	}

	/** Ticks between clicks for a random CPS in [MinCPS, MaxCPS]. */
	private double nextClickInterval() {
		double lo = Math.min(minCps.getDouble(), maxCps.getDouble());
		double hi = Math.max(minCps.getDouble(), maxCps.getDouble());
		double cps = lo == hi ? lo : ThreadLocalRandom.current().nextDouble(lo, hi);
		return 20.0 / cps;
	}

	private void drawTarget() {
		LivingEntity current = target;
		if (targetBox.isOn() && current != null && current.isAlive()) {
			Gizmos.cuboid(current.getBoundingBox(), GizmoStyle.stroke(Theme.style(style()), 1.5f));
		}
	}

	/** The entity being attacked right now, or null. */
	public LivingEntity target() {
		return target;
	}

	@Override
	public String hudInfo() {
		String rate = timing.is(Timing.CPS) ? minCps.display() + "-" + maxCps.display() + " cps" : "cd " + cooldown.display();
		return range.display() + " · " + rate + (mace.isOn() ? " · mace" : "");
	}
}
