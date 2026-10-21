package dev.redline.module.combat;

import dev.redline.event.events.RenderWorldEvent;
import dev.redline.event.events.TickEvent;
import net.minecraft.world.item.ItemStack;
import dev.redline.event.events.UseItemEvent;
import dev.redline.event.Priority;
import dev.redline.Redline;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.rotation.Rotation;
import dev.redline.rotation.RotationUtil;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.ui.Notifications;
import dev.redline.ui.click.Glass;
import dev.redline.util.CombatUtil;
import dev.redline.util.InventoryUtil;
import dev.redline.util.SlotSwitch;
import dev.redline.setting.BoolSetting;
import net.minecraft.world.InteractionHand;
import dev.redline.util.Trajectory;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pearl catching: after you throw a pearl, a wind charge is thrown so that it's exactly where the pearl
 * will be, at the moment the pearl gets there. The pearl hits the wind charge in mid-air and you're
 * teleported there — height for a mace smash, in any direction, not just straight up.
 * <p>
 * The pearl's path is simulated with vanilla's physics (it curves); the wind charge flies straight at a
 * constant 1.5 blocks/tick (plus your own motion), so for each future tick the module checks whether the
 * wind charge could reach the pearl's position in exactly that many ticks, and aims there.
 * <p>
 * The server adds a small random spread to every throw (up to ~1.4°, usually ~0.5°), which the client
 * can't know: up to ~0.8 blocks off at 35 blocks. The pearl hits anything within ~1.1 blocks, so catches
 * up to ~40 blocks (a steep throw's apex is 25–35 away) still land; {@code MaxDistance} skips farther ones.
 * <ul>
 *   <li>{@code CatchAt} Apex: at the pearl's highest point (most height). Earliest: as soon as possible.</li>
 *   <li>The head turns to the aim point at {@code AimSpeed} (silently; 0 = at once) and the throw only goes
 *   out once it's within {@code AimTolerance} — a slow turn can miss a catch a fast one makes.</li>
 *   <li>{@code UpOnly}: a pearl you throw goes straight up instead of where you look (your throw is held, the
 *   head turns up silently, then it goes) — and the wind charge catches it on the way up.</li>
 *   <li>Your speed counts: the wind charge inherits your motion the way the server computes it (last tick's
 *   movement), so catches work while flying an elytra, boosting or being knocked around.</li>
 *   <li>The wind charge is taken out of your hotbar visibly (like its number key) as soon as there's a
 *   catch to make, thrown from your hand, and your item comes back {@code MinSwitchBack}–{@code MaxSwitchBack}
 *   ticks later.</li>
 * </ul>
 */
public final class PearlCatcher extends Module {
	public enum CatchAt { Apex, Earliest }

	private static final double WIND_CHARGE_SPEED = 1.5;
	/** The pearl hits a wind charge it passes within ~1.1 blocks of; this adds a margin. */
	private static final double CLEARANCE = 1.6;

	private final EnumSetting<CatchAt> catchAt = choice("CatchAt",
		"Earliest: the fast legit catch, a few blocks out. Apex: at the highest point (more height, slower)", CatchAt.Earliest);
	private final NumberSetting minDistance = number("MinDistance", "Never catch closer than this to you, blocks (too close = teleport onto yourself)", 3.0, 1.0, 10.0, 0.5);
	private final NumberSetting lead = number("Lead", "Ticks the server's pearl is ahead of what you see (raise on laggy servers)", 1, 0, 5, 1);
	private final NumberSetting maxDistance = number("MaxDistance",
		"Don't try catches farther than this, blocks (vanilla's random spread grows with distance)", 40, 5, 64, 1);
	private final NumberSetting apexWindow = when(() -> catchAt.is(CatchAt.Apex),
		number("ApexWindow", "Apex: throw once the catch is within this many ticks of the highest point", 3, 0, 20, 1));
	private final NumberSetting aimSpeed = number("AimSpeed", "Head turn per tick toward the aim point (server-side), degrees; 0 = snap to it at once", 60, 0, 180, 1);
	private final NumberSetting minPearlAge = number("MinPearlAge",
		"Wait until your pearl has been in flight this many ticks before throwing (catches in its first tick have no margin for client/server timing)", 2, 0, 10, 1);
	private final NumberSetting aimTolerance = number("AimTolerance", "Throw once the head is this close to the aim, degrees", 2.0, 0.5, 10.0, 0.5);
	private final NumberSetting minSwitchDelay = number("MinSwitchDelay", "After taking the wind charge out, wait at least this before throwing, ticks", 0, 0, 5, 1);
	private final NumberSetting maxSwitchDelay = number("MaxSwitchDelay", "... and at most this, ticks", 1, 0, 5, 1);
	private final NumberSetting minSwitchBack = number("MinSwitchBack", "Shortest wait before your item comes back, ticks", 3, 0, 40, 1);
	private final NumberSetting maxSwitchBack = number("MaxSwitchBack", "Longest wait before your item comes back, ticks", 6, 0, 40, 1);

	private final BoolSetting upOnly = bool("UpOnly", "Pearls you throw go straight up (then get caught), not where you look", false);

	private final SlotSwitch slots = new SlotSwitch();
	/** UpOnly: the hotbar slot of a pearl throw being turned up for (-1 = none), and ticks waited. */
	private int upSlot = -1;
	private int upAge;
	private int switchWait;

	private final Set<Integer> handled = new HashSet<>();
	/**
	 * Where each of your pearls started and how many ticks ago. The client's copy of a pearl lags the
	 * server's by up to a few ticks between updates; its flight from the spawn is exact, so the server's
	 * pearl is simulated from here instead.
	 */
	private final Map<Integer, Launch> launches = new HashMap<>();

	private static final class Launch {
		final Vec3 position;
		final Vec3 velocity;
		int age;

		Launch(Vec3 position, Vec3 velocity) {
			this.position = position;
			this.velocity = velocity;
		}
	}
	private Vec3 plannedMeet;

	/**
	 * Pearls of yours that appear before this time (ms) are left alone — PearlFollow's throws, which
	 * should land next to the enemy, not get caught.
	 */
	private static volatile long skipUntil;
	private static volatile int skipCount;

	/** The next pearl you throw (within 2 s) isn't caught. */
	public static void skipNextPearl() {
		skipCount = 1;
		skipUntil = System.currentTimeMillis() + 2000;
	}

	public PearlCatcher() {
		super("PearlCatcher", "Catches your pearl mid-air with a wind charge", Category.Combat, Style.Ghost);
		on(TickEvent.Pre.class, e -> tick(mc.player));
		aimSpeed.onChange(speed -> {
			if (speed == 0 && mc.player != null) {
				instantNotice();
			}
		});
		// Before KillAura's ThrowTurn (normal priority), which then leaves this throw alone.
		on(UseItemEvent.class, this::onUseItem, Priority.HIGH);
		on(RenderWorldEvent.class, e -> {
			Vec3 meet = plannedMeet;
			if (meet != null) {
				Gizmos.cuboid(new AABB(meet, meet).inflate(0.25), GizmoStyle.stroke(Glass.ACCENT, 2f));
			}
		});
	}

	@Override
	protected void onEnable() {
		if (aimSpeed.getInt() == 0 && mc.player != null) {
			instantNotice(); // turned on while set to instant
		}
		handled.clear();
		launches.clear();
		plannedMeet = null;
		slots.reset();
		upSlot = -1;
	}

	@Override
	protected void onDisable() {
		slots.backNow();
	}

	/** One possible catch: aim along {@code aim} now and meet the pearl at {@code meet}. */
	private record Plan(Rotation aim, Vec3 meet) {
	}

	/** UpOnly: hold your pearl throw; it goes out straight up from {@link #throwUp}. */
	private void onUseItem(UseItemEvent event) {
		LocalPlayer player = mc.player;
		if (!upOnly.isOn() || player == null || mc.gui.screen() != null || event.isCancelled()) {
			return;
		}
		if (upSlot >= 0) {
			event.cancel(); // already turning up for one
			return;
		}
		ItemStack held = player.getMainHandItem();
		if (!held.is(Items.ENDER_PEARL) || player.getCooldowns().isOnCooldown(held)) {
			return;
		}
		event.cancel();
		upSlot = player.getInventory().getSelectedSlot();
		upAge = 0;
	}

	/** Turns the head straight up (Ghost: at AimSpeed) and throws the pearl along it. Gives up after 2 s. */
	private void throwUp(LocalPlayer player) {
		if (++upAge > 40 || !player.getInventory().getItem(upSlot).is(Items.ENDER_PEARL)) {
			upSlot = -1;
			return;
		}
		Rotation up = new Rotation(player.getYRot(), -90f);
		Rotation head = up;
		Rotation from = Redline.rotations().serverRotation();
		head = RotationUtil.snapToMouseGrid(from, RotationUtil.step(from, up, aimSpeed.getFloat()));
		Redline.rotations().request(head, Priority.HIGHEST);
		if (RotationUtil.angle(head, up) > aimTolerance.getDouble()) {
			return; // still turning up
		}
		CombatUtil.throwFromSlot(upSlot, head);
		upSlot = -1;
	}

	private void tick(LocalPlayer player) {
		slots.tick();
		if (upSlot >= 0) {
			throwUp(player);
			return;
		}
		plannedMeet = null;
		trackLaunches(player);
		ThrownEnderpearl pearl = ownPearl(player);
		int windCharge = InventoryUtil.findHotbar(stack -> stack.is(Items.WIND_CHARGE));
		if (pearl == null || windCharge < 0 || CombatUtil.onCooldown(windCharge) || mc.gui.screen() != null) {
			releaseIfHolding();
			return;
		}
		if (!slots.holding()) {
			// Out as soon as there's a pearl to catch: the turn (Ghost) or the plan's wait hides the delay.
			boolean already = player.getInventory().getSelectedSlot() == windCharge;
			slots.hold(windCharge);
			switchWait = already ? 0 : random(minSwitchDelay.getInt(), maxSwitchDelay.getInt());
		}
		Launch launch = launches.get(pearl.getId());
		if (launch != null && launch.age < minPearlAge.getInt()) {
			return; // too fresh: the client's view of it lags the server's by up to a tick
		}
		Plan plan = plan(player, pearl);
		if (switchWait > 0) {
			switchWait--;
		}
		if (plan == null) {
			return;
		}
		plannedMeet = plan.meet();
		Rotation aim = CombatUtil.silentTurn(plan.aim(), aimSpeed.getFloat());
		if (RotationUtil.angle(aim, plan.aim()) > aimTolerance.getDouble()) {
			return; // still turning; the plan is recomputed next tick
		}
		if (switchWait > 0) {
			return;
		}
		if (!player.getMainHandItem().is(Items.WIND_CHARGE)) {
			slots.hold(windCharge); // you switched away: take it out again
			return;
		}
		CombatUtil.silentRotate(aim);
		CombatUtil.withRotation(aim, () -> mc.gameMode.useItem(player, InteractionHand.MAIN_HAND));
		slots.releaseAfter(minSwitchBack.getInt(), maxSwitchBack.getInt());
		handled.add(pearl.getId());
	}

	private void releaseIfHolding() {
		if (slots.holding()) {
			slots.releaseAfter(minSwitchBack.getInt(), maxSwitchBack.getInt());
		}
	}

	private static int random(int a, int b) {
		int lo = Math.min(a, b);
		int hi = Math.max(a, b);
		return lo == hi ? lo : java.util.concurrent.ThreadLocalRandom.current().nextInt(lo, hi + 1);
	}

	/** Remember new pearls' spawn state, age the rest, forget the ones that landed. */
	private void trackLaunches(LocalPlayer player) {
		Set<Integer> alive = new HashSet<>();
		for (Entity entity : mc.level.entitiesForRendering()) {
			if (entity instanceof ThrownEnderpearl pearl && pearl.getOwner() == player) {
				alive.add(pearl.getId());
				Launch launch = launches.get(pearl.getId());
				if (launch == null) {
					launches.put(pearl.getId(), new Launch(pearl.position(), pearl.getDeltaMovement()));
					if (skipCount > 0 && System.currentTimeMillis() <= skipUntil) {
						skipCount--;
						handled.add(pearl.getId()); // a PearlFollow throw
					}
				} else {
					launch.age++;
				}
			}
		}
		launches.keySet().retainAll(alive);
		handled.retainAll(alive);
	}

	/** Your newest pearl in the air that hasn't been caught yet. */
	private ThrownEnderpearl ownPearl(LocalPlayer player) {
		ThrownEnderpearl newest = null;
		for (Entity entity : mc.level.entitiesForRendering()) {
			if (entity instanceof ThrownEnderpearl pearl && pearl.getOwner() == player && !handled.contains(pearl.getId())
				&& (newest == null || pearl.getId() > newest.getId())) {
				newest = pearl;
			}
		}
		return newest;
	}

	/**
	 * How the server sees a catch: each tick the pearl moves along a segment (from its position at tick k
	 * to tick k+1) and hits a wind charge sitting near that segment. Thrown now, the wind charge is at
	 * {@code start + motion·k + 1.5·k·dir} at tick k. So for each k, find the point on the pearl's k-th
	 * segment exactly 1.5·k from {@code start + motion·k}: aiming there puts the wind charge right on
	 * the pearl's path at the moment the pearl passes through.
	 */
	private Plan plan(LocalPlayer player, ThrownEnderpearl pearl) {
		Launch launch = launches.get(pearl.getId());
		if (launch == null) {
			return null;
		}
		Trajectory.Path path = Trajectory.simulate(launch.position, launch.velocity, Trajectory.Spec.PEARL, 200, pearl, e -> false);
		List<Vec3> points = path.points();
		Vec3 start = Trajectory.launchPoint(player, Trajectory.Spec.WIND_CHARGE);
		// What the wind charge inherits: the server's "known movement" (last tick's position change), which is
		// what counts at speed — elytra, rockets, knockback — not the client's velocity.
		Vec3 own = Trajectory.knownMovement(player);
		Vec3 motion = new Vec3(own.x, player.onGround() ? 0 : own.y, own.z);
		int offset = launch.age + lead.getInt(); // the server pearl's index on its path right now

		int apex = 0;
		for (int i = 1; i < points.size(); i++) {
			if (points.get(i).y > points.get(apex).y) {
				apex = i;
			}
		}
		Vec3 bestMeet = null;
		Vec3 bestFrom = null;
		int bestGap = Integer.MAX_VALUE;
		int bestTick = 0;
		for (int k = 1; k + offset + 1 < points.size() && WIND_CHARGE_SPEED * k <= maxDistance.getDouble(); k++) {
			Vec3 from = start.add(motion.scale(k));
			Vec3 meet = pointAtDistance(points.get(k + offset), points.get(k + offset + 1), from, WIND_CHARGE_SPEED * k);
			if (meet == null || meet.distanceTo(start) < minDistance.getDouble()
				|| touchesTooClose(points, start, motion, meet.subtract(from).normalize(), k, offset)) {
				continue;
			}
			int gap = catchAt.is(CatchAt.Earliest) ? 0 : Math.abs(k + offset - apex);
			if (gap < bestGap) {
				bestGap = gap;
				bestMeet = meet;
				bestFrom = from;
				bestTick = k;
			}
			if (catchAt.is(CatchAt.Earliest)) {
				break;
			}
		}
		if (bestMeet == null) {
			return null;
		}
		// Apex: the reachable catch closest to the highest point. Waiting lets it move nearer the apex, but
		// also farther away — throw once it's near the apex, near MaxDistance, or the apex is behind.
		boolean nearLimit = WIND_CHARGE_SPEED * (bestTick + 2) > maxDistance.getDouble();
		if (catchAt.is(CatchAt.Apex) && bestGap > apexWindow.getInt() && !nearLimit && apex > offset + 1) {
			return null;
		}
		return new Plan(RotationUtil.toward(bestFrom, bestMeet), bestMeet);
	}

	/**
	 * Whether the pearl would already hit the wind charge before the planned meeting at a point closer than
	 * {@code MinDistance} — e.g. right after a throw, when both are still at your eyes. (Touching earlier but
	 * farther out is fine: that's just the same catch a tick sooner.)
	 */
	private boolean touchesTooClose(List<Vec3> points, Vec3 start, Vec3 motion, Vec3 dir, int meetTick, int offset) {
		for (int j = 0; j < meetTick; j++) {
			Vec3 wind = start.add(motion.scale(j)).add(dir.scale(WIND_CHARGE_SPEED * j));
			if (wind.distanceTo(start) < minDistance.getDouble()
				&& distanceToSegment(wind, points.get(j + offset), points.get(j + offset + 1)) < CLEARANCE) {
				return true;
			}
		}
		return false;
	}

	private static double distanceToSegment(Vec3 p, Vec3 a, Vec3 b) {
		Vec3 d = b.subtract(a);
		double len = d.dot(d);
		double t = len < 1e-9 ? 0 : Math.clamp(p.subtract(a).dot(d) / len, 0, 1);
		return p.distanceTo(a.add(d.scale(t)));
	}

	/** The point on segment a→b at exactly {@code distance} from {@code center}, or null (first one along a→b). */
	private static Vec3 pointAtDistance(Vec3 a, Vec3 b, Vec3 center, double distance) {
		Vec3 d = b.subtract(a);
		Vec3 f = a.subtract(center);
		double qa = d.dot(d);
		double qb = 2 * f.dot(d);
		double qc = f.dot(f) - distance * distance;
		double disc = qb * qb - 4 * qa * qc;
		if (qa < 1e-9 || disc < 0) {
			return null;
		}
		double root = Math.sqrt(disc);
		for (double s : new double[] {(-qb - root) / (2 * qa), (-qb + root) / (2 * qa)}) {
			if (s >= 0 && s <= 1) {
				return a.add(d.scale(s));
			}
		}
		return null;
	}

	/** AimSpeed 0 makes the head jump to the aim point in one tick: worth knowing, it's the one setting that looks inhuman. */
	private static void instantNotice() {
		Notifications.info("PearlCatcher: instant aim", "AimSpeed is 0: the head snaps to the aim point at once");
	}

	@Override
	public String hudInfo() {
		return aimSpeed.getInt() == 0 ? "instant · " + catchAt.display() : catchAt.display();
	}
}
