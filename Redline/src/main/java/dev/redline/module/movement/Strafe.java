package dev.redline.module.movement;

import dev.redline.Redline;
import dev.redline.event.events.PlayerMoveEvent;
import dev.redline.event.events.RenderWorldEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.ui.click.Glass;
import dev.redline.util.MoveUtil;
import dev.redline.util.Targets;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Full air control: your current speed is turned toward the keys you're holding, instantly, instead of
 * vanilla's slow air steering ({@code Strength} blends between vanilla and full control).
 * <p>
 * {@code AroundTarget} ("target strafe"): while you hold a movement key near a target, you circle it at
 * exactly {@code Radius} blocks, at whatever speed you're moving (best with Speed or Fly). Left/right
 * choose the direction; it flips when you hit a wall or, with {@code AvoidEdges}, before a drop.
 */
public final class Strafe extends Module {
	private final NumberSetting strength = number("Strength", "0 = vanilla air steering, 1 = instant direction changes", 1.00, 0.00, 1.00, 0.05);
	private final BoolSetting onGround = bool("OnGround", "Also on the ground (instant turns while walking)", false);

	private final BoolSetting aroundTarget = bool("AroundTarget", "Circle around the nearest target at a fixed distance", false);
	private final NumberSetting radius = when(aroundTarget::isOn, number("Radius", "Distance to keep from the target, blocks", 3.0, 0.5, 8.0, 0.1));
	private final NumberSetting range = when(aroundTarget::isOn, number("Range", "Start circling targets within this distance, blocks", 6.0, 1.0, 16.0, 0.5));
	private final BoolSetting requireSpeed = when(aroundTarget::isOn, bool("RequireSpeed", "Only circle while Speed or Fly is on", true));
	private final BoolSetting avoidEdges = when(aroundTarget::isOn, bool("AvoidEdges", "Turn around instead of circling off a drop", true));
	private final NumberSetting edgeDepth = when(() -> aroundTarget.isOn() && avoidEdges.isOn(),
		number("EdgeDepth", "AvoidEdges: a drop deeper than this counts as an edge, blocks", 3, 1, 16, 1));
	private final BoolSetting showCircle = when(aroundTarget::isOn, bool("ShowCircle", "Draw the circle around the target", true));
	private final Targets targets = targets(true, false, false);

	/** +1 or -1: which way around the circle. */
	private int direction = 1;
	private int flipCooldown;
	private LivingEntity circling;

	public Strafe() {
		super("Strafe", "Instant air control, or circle around a target", Category.Movement, Style.Blatant);
		targets.settings().forEach(s -> s.visibleWhen(aroundTarget::isOn));
		on(PlayerMoveEvent.class, this::onMove);
		on(RenderWorldEvent.class, e -> {
			LivingEntity target = circling;
			if (target != null && showCircle.isOn()) {
				Gizmos.circle(target.position().add(0, 0.05, 0), radius.getFloat(), GizmoStyle.stroke(Glass.ACCENT, 2f));
			}
		});
	}

	@Override
	protected void onEnable() {
		circling = null;
		flipCooldown = 0;
	}

	private void onMove(PlayerMoveEvent event) {
		LocalPlayer player = mc.player;
		circling = null;
		if (!MoveUtil.hasMovementInput(player) || player.getAbilities().flying && !flyOn()) {
			return;
		}
		if (aroundTarget.isOn() && (!requireSpeed.isOn() || speedOrFlyOn())) {
			List<LivingEntity> found = targets.inRange(player, range.getDouble());
			if (!found.isEmpty()) {
				circle(event, player, found.getFirst());
				return;
			}
		}
		if (player.onGround() && !onGround.isOn()) {
			return;
		}
		Vec3 m = event.movement();
		double speed = MoveUtil.horizontalSpeed(m);
		Vec3 dir = MoveUtil.inputDirection(player);
		double t = strength.getDouble();
		event.setMovement(m.x + (dir.x * speed - m.x) * t, m.y, m.z + (dir.z * speed - m.z) * t);
	}

	private void circle(PlayerMoveEvent event, LocalPlayer player, LivingEntity target) {
		circling = target;
		var keys = player.input.keyPresses;
		if (keys.left() != keys.right()) {
			direction = keys.left() ? 1 : -1;
		}
		if (flipCooldown > 0) {
			flipCooldown--;
		} else if (player.horizontalCollision) {
			direction = -direction;
			flipCooldown = 10;
		}

		Vec3 m = event.movement();
		double speed = Math.max(MoveUtil.horizontalSpeed(m), 0.05);
		Vec3 next = pointAhead(player, target, speed, direction);
		if (avoidEdges.isOn() && !flyOn() && overDrop(next)) {
			Vec3 other = pointAhead(player, target, speed, -direction);
			if (overDrop(other)) {
				return; // both ways are drops: leave the movement to the player
			}
			direction = -direction;
			next = other;
		}
		Vec3 delta = new Vec3(next.x - player.getX(), 0, next.z - player.getZ());
		double length = delta.horizontalDistance();
		if (length < 1e-6) {
			return;
		}
		// Head for the next point on the circle at your current speed: this also pulls you back onto
		// the circle when you're closer or farther than Radius.
		event.setMovement(delta.x / length * speed, m.y, delta.z / length * speed);
	}

	/** The point on the circle one tick of movement ahead, in {@code dir}. */
	private Vec3 pointAhead(LocalPlayer player, LivingEntity target, double speed, int dir) {
		double r = radius.getDouble();
		double angle = Math.atan2(player.getZ() - target.getZ(), player.getX() - target.getX());
		double next = angle + dir * speed / r;
		return new Vec3(target.getX() + Math.cos(next) * r, player.getY(), target.getZ() + Math.sin(next) * r);
	}

	/** No solid block within {@code EdgeDepth} blocks under {@code pos}. */
	private boolean overDrop(Vec3 pos) {
		for (int dy = 1; dy <= edgeDepth.getInt(); dy++) {
			BlockPos below = BlockPos.containing(pos.x, pos.y - dy, pos.z);
			if (!mc.level.getBlockState(below).getCollisionShape(mc.level, below).isEmpty()) {
				return false;
			}
		}
		return true;
	}

	private static boolean flyOn() {
		return Redline.modules().get(Fly.class).isEnabled();
	}

	private static boolean speedOrFlyOn() {
		return Redline.modules().get(Speed.class).isEnabled() || flyOn();
	}

	@Override
	public String hudInfo() {
		return aroundTarget.isOn() ? "Circle " + radius.display() : strength.display();
	}
}
