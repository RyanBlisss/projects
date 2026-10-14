package dev.redline.module.combat;

import dev.redline.Redline;
import dev.redline.event.Priority;
import dev.redline.event.events.RenderWorldEvent;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.rotation.Rotation;
import dev.redline.rotation.RotationUtil;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.NumberSetting;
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
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Attacks nearby entities automatically.
 * <ul>
 *   <li><b>Ghost</b>: only targets inside your field of view, turns the camera through the same path
 *   mouse input uses (at {@code AimSpeed}, on the mouse grid), and only attacks once vanilla's own
 *   crosshair pick lands on the target — reach and walls are exactly vanilla's.</li>
 *   <li><b>Blatant</b>: 360°, optional silent rotations, instant snaps, through walls, and a choice of
 *   attacking before or after the tick's movement packet.</li>
 * </ul>
 * Each attack reproduces a 26.3 vanilla click: {@code ServerboundAttackPacket}, then
 * {@code ServerboundPunchPacket} (the swing itself is client-side only now).
 */
public final class KillAura extends Module {
	public enum Timing { Cooldown, CPS }

	public enum Rotations { Silent, Client, None }

	public enum AimPoint { Nearest, Center, Head }

	public enum Sort { Distance, Health, Angle }

	public enum Phase { Pre, Post }

	/** Vanilla {@code Entity.turn} multiplies mouse deltas by this. */
	private static final double TURN_FACTOR = 0.15;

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

	// Ghost
	private final NumberSetting fov = ghostOnly(number("FOV", "Only target entities within this view cone, degrees", 70, 1, 360, 1));
	private final NumberSetting aimSpeed = ghostOnly(number("AimSpeed", "Max camera turn per tick per axis, degrees", 6.0, 0.5, 90.0, 0.5));

	// Blatant
	private final EnumSetting<Rotations> rotations = blatantOnly(choice("Rotations",
		"Silent: only the server sees you aim. Client: camera turns. None: no aiming", Rotations.Silent));
	private final NumberSetting turnSpeed = blatantOnly(number("TurnSpeed", "Max degrees per tick per axis (0 = instant snap)", 0, 0, 180, 1));
	private final BoolSetting mouseGrid = blatantOnly(bool("MouseGrid", "Snap rotation changes to your sensitivity's mouse step", true));
	private final EnumSetting<AimPoint> aimPoint = blatantOnly(choice("AimPoint", "Where on the hitbox to aim", AimPoint.Nearest));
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
	private double clickBudget;
	private double clickInterval;

	public KillAura() {
		super("KillAura", "Automatically attacks entities in range", Category.Combat, Style.Ghost, Style.Blatant);
		on(TickEvent.Pre.class, e -> onTickStart(), Priority.HIGH);
		on(TickEvent.Post.class, e -> {
			if (isBlatant() && phase.is(Phase.Post)) {
				tryAttack();
			}
		});
		on(RenderWorldEvent.class, e -> drawTarget());
	}

	@Override
	protected void onEnable() {
		target = null;
		clickBudget = 0;
		clickInterval = nextClickInterval();
	}

	private boolean isBlatant() {
		return style() == Style.Blatant;
	}

	private void onTickStart() {
		LocalPlayer player = mc.player;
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
			if (!players.isOn() || (!teammates.isOn() && player.isAlliedTo(entity))) {
				return false;
			}
		} else if (entity instanceof Enemy ? !hostiles.isOn() : !passives.isOn()) {
			return false;
		}
		if (!isBlatant() && RotationUtil.angle(view, RotationUtil.toward(eye, entity.getBoundingBox().getCenter())) > fov.getDouble() / 2) {
			return false;
		}
		return (isBlatant() && throughWalls.isOn()) || player.hasLineOfSight(entity);
	}

	// ---- aiming -------------------------------------------------------------

	/** Turns the camera like the mouse would: {@code Entity.turn}, on the sensitivity grid, speed-limited. */
	private void aimGhost(LocalPlayer player, LivingEntity target) {
		Vec3 eye = player.getEyePosition();
		Rotation from = new Rotation(player.getYRot(), player.getXRot());
		Rotation goal = RotationUtil.toward(eye, RotationUtil.closestPoint(target.getBoundingBox().deflate(0.1), eye));
		Rotation next = RotationUtil.snapToMouseGrid(from, RotationUtil.step(from, goal, aimSpeed.getFloat()));
		player.turn((next.yaw() - from.yaw()) / TURN_FACTOR, (next.pitch() - from.pitch()) / TURN_FACTOR);
	}

	private void aimBlatant(LocalPlayer player, LivingEntity target) {
		if (rotations.is(Rotations.None)) {
			return;
		}

		Vec3 eye = player.getEyePosition();
		Rotation from = rotations.is(Rotations.Silent)
			? Redline.rotations().serverRotation()
			: new Rotation(player.getYRot(), player.getXRot());
		Rotation goal = RotationUtil.toward(eye, aimPoint(target.getBoundingBox(), eye));
		Rotation next = RotationUtil.step(from, goal, turnSpeed.getFloat());
		if (mouseGrid.isOn()) {
			next = RotationUtil.snapToMouseGrid(from, next);
		}

		if (rotations.is(Rotations.Silent)) {
			Redline.rotations().request(next, Priority.HIGH);
		} else {
			player.setYRot(next.yaw());
			player.setXRot(next.pitch());
		}
	}

	private Vec3 aimPoint(AABB box, Vec3 eye) {
		return switch (aimPoint.get()) {
			case Center -> box.getCenter();
			case Head -> new Vec3((box.minX + box.maxX) / 2, box.maxY - 0.15, (box.minZ + box.maxZ) / 2);
			// Nearest point, pulled slightly inside so the ray can't graze past the edge.
			case Nearest -> RotationUtil.closestPoint(box.deflate(0.05), eye);
		};
	}

	// ---- attacking ----------------------------------------------------------

	private void tryAttack() {
		LocalPlayer player = mc.player;
		if (target == null || !target.isAlive() || player.isUsingItem() || !canHit(player, target)) {
			return;
		}

		if (timing.is(Timing.Cooldown)) {
			if (player.getAttackStrengthScale(0.5f) >= cooldown.getFloat()) {
				attack(player, target);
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
		if (!isBlatant()) {
			// Exactly what a click would hit: vanilla's crosshair pick (reach, walls, hitbox).
			return mc.hitResult instanceof EntityHitResult hit && hit.getEntity() == target;
		}

		Vec3 eye = player.getEyePosition();
		AABB box = target.getBoundingBox();
		if (box.distanceToSqr(eye) > range.getDouble() * range.getDouble()) {
			return false;
		}
		if (!requireAim.isOn() || rotations.is(Rotations.None)) {
			return true;
		}
		Rotation aimed = rotations.is(Rotations.Silent)
			? Redline.rotations().serverRotation()
			: new Rotation(player.getYRot(), player.getXRot());
		return RotationUtil.hits(eye, aimed, box, range.getDouble());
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

	@Override
	public String hudInfo() {
		String rate = timing.is(Timing.CPS) ? minCps.display() + "-" + maxCps.display() + " cps" : "cd " + cooldown.display();
		return range.display() + " · " + rate;
	}
}
