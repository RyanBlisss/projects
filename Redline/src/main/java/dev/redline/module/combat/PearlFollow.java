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
import dev.redline.ui.click.Glass;
import dev.redline.util.CombatUtil;
import dev.redline.util.InventoryUtil;
import dev.redline.util.Targets;
import dev.redline.util.Trajectory;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * When an enemy pearls away, works out where their pearl lands and throws yours to land right next to
 * it — {@code Offset} blocks short of their spot, on your side. Your pearl is never caught by PearlCatcher.
 * <p>
 * Their landing spot is simulated from the pearl's first state your client sees (vanilla physics, see
 * {@link Trajectory}); yours is solved by trying throw angles until one lands within {@code MaxError} of
 * the goal. {@code Arc} Low is the flat, fast throw; High lobs it (longer flight, clears walls).
 * <ul>
 *   <li><b>Ghost</b>: waits a human {@code MinDelay}–{@code MaxDelay}, turns the head at {@code AimSpeed}
 *   (silently) and throws once it's on the angle. <b>Blatant</b>: throws instantly.</li>
 * </ul>
 */
public final class PearlFollow extends Module {
	public enum Arc { Low, High }

	private final NumberSetting followRange = number("FollowRange", "Only follow enemies within this distance of you, blocks", 24, 4, 64, 1);
	private final NumberSetting maxThrow = number("MaxThrow", "Don't follow to spots farther than this from you, blocks", 40, 5, 80, 1);
	private final NumberSetting offset = number("Offset", "Land this far short of their spot (toward you), blocks", 1.5, 0.0, 5.0, 0.25);
	private final NumberSetting maxError = number("MaxError", "Only throw if your pearl lands within this of the goal, blocks", 2.0, 0.5, 6.0, 0.25);
	private final EnumSetting<Arc> arc = choice("Arc", "Low: flat and fast. High: a lob (slower, clears obstacles)", Arc.Low);
	private final NumberSetting minDelay = number("MinDelay", "Shortest reaction after their pearl appears, ms", 150, 0, 1000, 10);
	private final NumberSetting maxDelay = number("MaxDelay", "Longest reaction, ms", 300, 0, 1000, 10);
	private final BoolSetting showLanding = bool("ShowLanding", "Mark their landing spot and your goal", true);
	private final NumberSetting aimSpeed = ghostOnly(number("AimSpeed", "Head turn per tick toward the throw (server-side), degrees", 60, 5, 180, 1));
	private final NumberSetting aimTolerance = ghostOnly(number("AimTolerance", "Throw once the head is this close to the angle, degrees", 1.5, 0.25, 10.0, 0.25));
	private final Targets targets = targets(true, false, false);

	/** Pearls already handled (followed or skipped). */
	private final Set<Integer> seen = new HashSet<>();
	private Follow follow;

	/** A pearl being followed: where it lands, where we aim to land, when we may throw, the throw angle. */
	private static final class Follow {
		final int pearlId;
		final Vec3 landing;
		final Vec3 goal;
		final long throwAt;
		Rotation aim;
		int age;

		Follow(int pearlId, Vec3 landing, Vec3 goal, long throwAt) {
			this.pearlId = pearlId;
			this.landing = landing;
			this.goal = goal;
			this.throwAt = throwAt;
		}
	}

	public PearlFollow() {
		super("PearlFollow", "Pearls next to where an enemy's pearl lands", Category.Combat, Style.Ghost, Style.Blatant);
		on(TickEvent.Pre.class, e -> tick(mc.player), Priority.HIGH);
		on(RenderWorldEvent.class, e -> {
			Follow current = follow;
			if (current != null && showLanding.isOn()) {
				Gizmos.cuboid(new AABB(current.landing, current.landing).inflate(0.3), GizmoStyle.stroke(0xFFE0533F, 2f));
				Gizmos.cuboid(new AABB(current.goal, current.goal).inflate(0.25), GizmoStyle.stroke(Glass.ACCENT, 2f));
			}
		});
	}

	@Override
	protected void onEnable() {
		seen.clear();
		follow = null;
	}

	private void tick(LocalPlayer player) {
		if (follow == null) {
			follow = spot(player);
			if (follow == null) {
				return;
			}
		}
		Follow current = follow;
		int pearl = InventoryUtil.findHotbar(stack -> stack.is(Items.ENDER_PEARL));
		if (++current.age > 60 || pearl < 0 || mc.gui.screen() != null) {
			follow = null; // gave up (3 s), or nothing to throw
			return;
		}
		if (System.currentTimeMillis() < current.throwAt || CombatUtil.onCooldown(pearl)) {
			return;
		}
		// Re-solve from where you are now (you may have moved since spotting it).
		current.aim = solve(player, current.goal, current.aim);
		if (current.aim == null) {
			follow = null;
			return;
		}
		Rotation head = current.aim;
		if (style() == Style.Ghost) {
			Rotation from = Redline.rotations().serverRotation();
			head = RotationUtil.snapToMouseGrid(from, RotationUtil.step(from, current.aim, aimSpeed.getFloat()));
			Redline.rotations().request(head, Priority.HIGHEST);
			if (RotationUtil.angle(head, current.aim) > aimTolerance.getDouble()) {
				return;
			}
		}
		PearlCatcher.skipNextPearl();
		Redline.rotations().request(head, Priority.HIGHEST);
		CombatUtil.withRotation(head, () -> {
			throwPearl(pearl);
			return null;
		});
		follow = null;
	}

	private void throwPearl(int slot) {
		int previous = mc.player.getInventory().getSelectedSlot();
		if (previous != slot) {
			InventoryUtil.selectSlot(slot);
		}
		mc.gameMode.useItem(mc.player, net.minecraft.world.InteractionHand.MAIN_HAND);
		if (previous != slot) {
			InventoryUtil.selectSlot(previous);
		}
	}

	/** A new enemy pearl worth following, or null. */
	private Follow spot(LocalPlayer player) {
		Set<Integer> alive = new HashSet<>();
		Follow found = null;
		for (Entity entity : mc.level.entitiesForRendering()) {
			if (!(entity instanceof ThrownEnderpearl pearl)) {
				continue;
			}
			alive.add(pearl.getId());
			if (found != null || !seen.add(pearl.getId())) {
				continue;
			}
			if (!(pearl.getOwner() instanceof Player owner) || owner == player || !targets.accepts(player, owner)
				|| owner.distanceTo(player) > followRange.getDouble()) {
				continue;
			}
			Trajectory.Path path = Trajectory.simulate(pearl.position(), pearl.getDeltaMovement(), Trajectory.Spec.PEARL, 300, pearl,
				e -> e != owner && e != player && Trajectory.hittable(e));
			if (path.hit() == null) {
				continue; // into the void
			}
			Vec3 landing = path.end();
			Vec3 toUs = new Vec3(player.getX() - landing.x, 0, player.getZ() - landing.z);
			Vec3 goal = toUs.length() < 1e-3 ? landing : landing.add(toUs.normalize().scale(Math.min(offset.getDouble(), toUs.length())));
			if (goal.distanceTo(player.position()) > maxThrow.getDouble()) {
				continue;
			}
			int lo = Math.min(minDelay.getInt(), maxDelay.getInt());
			int hi = Math.max(minDelay.getInt(), maxDelay.getInt());
			long delay = style() == Style.Blatant ? 0 : lo == hi ? lo : ThreadLocalRandom.current().nextInt(lo, hi + 1);
			found = new Follow(pearl.getId(), landing, goal, System.currentTimeMillis() + delay);
		}
		seen.retainAll(alive);
		return found;
	}

	/**
	 * The throw angle that lands your pearl closest to {@code goal}: yaw straight at it, pitch searched.
	 * Usually two pitches work — a flat throw and a lob. The coarse pass walks from the flat end (Low) or
	 * the lob end (High) and takes the first valley that lands within MaxError; later calls only refine
	 * around the last answer. Null if nothing lands close enough.
	 */
	private Rotation solve(LocalPlayer player, Vec3 goal, Rotation previous) {
		Vec3 start = Trajectory.launchPoint(player, Trajectory.Spec.PEARL);
		float yaw = RotationUtil.toward(start, goal).yaw();
		float bestPitch = Float.NaN;
		double bestError = Double.MAX_VALUE;
		if (previous == null) {
			// Pitch 89 is straight down, -89 straight up: Low walks up from the flat side, High down from the top.
			float first = arc.is(Arc.Low) ? 60 : -89;
			float step = arc.is(Arc.Low) ? -1 : 1;
			for (float pitch = first; pitch >= -89 && pitch <= 89; pitch += step) {
				double error = landingError(player, start, new Rotation(yaw, pitch), goal);
				if (error < bestError) {
					bestError = error;
					bestPitch = pitch;
				} else if (bestError <= maxError.getDouble()) {
					break; // past the bottom of the first good valley
				}
			}
			if (Float.isNaN(bestPitch) || bestError > maxError.getDouble()) {
				return null;
			}
			previous = new Rotation(yaw, bestPitch);
			bestPitch = Float.NaN;
			bestError = Double.MAX_VALUE;
		}
		for (float pitch = previous.pitch() - 2; pitch <= previous.pitch() + 2; pitch += 0.25f) {
			double error = landingError(player, start, new Rotation(yaw, pitch), goal);
			if (error < bestError) {
				bestError = error;
				bestPitch = pitch;
			}
		}
		return Float.isNaN(bestPitch) || bestError > maxError.getDouble() ? null : new Rotation(yaw, Math.clamp(bestPitch, -90f, 90f));
	}

	private double landingError(LocalPlayer player, Vec3 start, Rotation rotation, Vec3 goal) {
		Vec3 velocity = Trajectory.launchVelocity(player, rotation, Trajectory.Spec.PEARL);
		Trajectory.Path path = Trajectory.simulate(start, velocity, Trajectory.Spec.PEARL, 200, player, e -> e != player && Trajectory.hittable(e));
		return path.hit() == null ? Double.MAX_VALUE : path.end().distanceTo(goal);
	}

	@Override
	public String hudInfo() {
		return arc.display();
	}
}
