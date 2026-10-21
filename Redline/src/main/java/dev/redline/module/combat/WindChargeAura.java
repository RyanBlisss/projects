package dev.redline.module.combat;

import dev.redline.Redline;
import dev.redline.event.Priority;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.rotation.Rotation;
import dev.redline.rotation.RotationUtil;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.CombatUtil;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.AbstractWindCharge;
import net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.BreezeWindCharge;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Hits other people's wind charges out of the air. A hit wind charge flies off along the hitter's look
 * direction — the one the <em>server</em> has at that moment — so it goes wherever you're looking (ruining
 * a pearl catch, or sending it back).
 * <ul>
 *   <li>{@code Direction} Camera: the hit goes out with your camera's rotation, so the charge goes where
 *   you look. AtCharge: the head turns to the charge first (looks like a real swing at it), and the
 *   charge flies on away from you.</li>
 *   <li><b>Ghost</b>: only charges in your view cone; the head turns at {@code AimSpeed} and only hits
 *   once the rotation is on the charge. <b>Blatant</b>: any direction, instant.</li>
 * </ul>
 * The charge moves ~1.5 blocks a tick, so its position is led by {@code Lead} ticks. The hit goes out at
 * the start of the next tick: by then the movement packet carrying the rotation is in, so the server deflects
 * along it — and the hit still comes before that tick's movement packet, like a real click (hits sent after the
 * movement packet are what "Post" checks flag).
 */
public final class WindChargeAura extends Module {
	public enum Direction { Camera, AtCharge }

	private final EnumSetting<Direction> direction = choice("Direction",
		"Camera: the charge goes where you look. AtCharge: turn to it first, it flies on away from you", Direction.Camera);
	private final NumberSetting range = number("Range", "Hit charges within this distance, blocks (vanilla reach 3.00)", 3.0, 1.0, 6.0, 0.05);
	private final NumberSetting lead = number("Lead", "Ticks to lead the charge by (it's fast; raise on laggy servers)", 1, 0, 4, 1);
	private final BoolSetting ignoreOwn = bool("IgnoreOwn", "Leave your own wind charges alone", true);
	private final BoolSetting breeze = bool("Breeze", "Also breezes' wind charges", false);
	private final NumberSetting minDelay = number("MinDelay", "Shortest wait after spotting a charge, ms", 0, 0, 300, 10);
	private final NumberSetting maxDelay = number("MaxDelay", "Longest wait, ms", 0, 0, 300, 10);
	private final BoolSetting swing = bool("Swing", "Play the swing animation", true);
	private final NumberSetting fov = ghostOnly(number("FOV", "Only charges within this view cone, degrees", 120, 10, 360, 5));
	private final NumberSetting aimSpeed = ghostOnly(number("AimSpeed", "AtCharge: head turn per tick (server-side), degrees", 60, 5, 180, 1));

	private Entity spotted;
	private long hitAt;
	/** Hit at the start of the next tick, after the rotation went out. */
	private Entity pendingHit;

	public WindChargeAura() {
		super("WindChargeAura", "Hits other players' wind charges where you look", Category.Combat, Style.Ghost, Style.Blatant);
		on(TickEvent.Pre.class, e -> tick(mc.player), Priority.HIGH);
		// Highest: the hit goes out before this tick's own aiming (which would plan a new one).
		on(TickEvent.Pre.class, e -> {
			Entity charge = pendingHit;
			pendingHit = null;
			if (charge != null && charge.isAlive()) {
				CombatUtil.attack(charge, swing.isOn());
			}
		}, Priority.HIGHEST);
	}

	@Override
	protected void onEnable() {
		spotted = null;
		pendingHit = null;
	}

	private void tick(LocalPlayer player) {
		if (mc.gui.screen() != null) {
			return;
		}
		AbstractWindCharge charge = find(player);
		if (charge == null) {
			spotted = null;
			return;
		}
		long now = System.currentTimeMillis();
		if (charge != spotted) {
			spotted = charge;
			int lo = Math.min(minDelay.getInt(), maxDelay.getInt());
			int hi = Math.max(minDelay.getInt(), maxDelay.getInt());
			hitAt = now + (lo == hi ? lo : ThreadLocalRandom.current().nextInt(lo, hi + 1));
		}
		if (now < hitAt) {
			return;
		}
		Vec3 eye = player.getEyePosition();
		AABB box = ledBox(charge);
		if (direction.is(Direction.AtCharge)) {
			Rotation goal = RotationUtil.toward(eye, box.getCenter());
			Rotation head;
			if (style() == Style.Ghost) {
				head = CombatUtil.silentTurn(goal, aimSpeed.getFloat());
			} else {
				head = goal;
				Redline.rotations().request(goal, Priority.HIGHEST);
			}
			if (!RotationUtil.hits(eye, head, box.inflate(0.1), range.getDouble() + 1)) {
				return; // still turning
			}
		} else {
			// The hit has to leave with the camera's rotation, or the charge goes where a silent aim points.
			Rotation camera = new Rotation(player.getYRot(), player.getXRot());
			Redline.rotations().request(camera, Priority.HIGHEST);
		}
		pendingHit = charge;
		spotted = null;
	}

	/** The nearest charge in range (by its led position) that isn't yours. */
	private AbstractWindCharge find(LocalPlayer player) {
		Vec3 eye = player.getEyePosition();
		AbstractWindCharge best = null;
		double bestDistance = Double.MAX_VALUE;
		for (Entity entity : mc.level.entitiesForRendering()) {
			if (!(entity instanceof AbstractWindCharge charge) || !charge.isAlive()
				|| (ignoreOwn.isOn() && charge.getOwner() == player) || (!breeze.isOn() && charge instanceof BreezeWindCharge)) {
				continue;
			}
			AABB box = ledBox(charge);
			double distance = box.distanceToSqr(eye);
			if (distance > range.getDouble() * range.getDouble() || distance >= bestDistance) {
				continue;
			}
			if (style() == Style.Ghost && (!CombatUtil.inFov(player, box.getCenter(), fov.getDouble()) || !player.hasLineOfSight(charge))) {
				continue;
			}
			best = charge;
			bestDistance = distance;
		}
		return best;
	}

	private AABB ledBox(Entity charge) {
		return charge.getBoundingBox().move(charge.getDeltaMovement().scale(lead.getInt()));
	}

	@Override
	public String hudInfo() {
		return direction.display();
	}
}
