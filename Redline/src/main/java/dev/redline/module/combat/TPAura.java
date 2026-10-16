package dev.redline.module.combat;

import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.rotation.Rotation;
import dev.redline.rotation.RotationUtil;
import dev.redline.setting.NumberSetting;
import dev.redline.util.CombatUtil;
import dev.redline.util.PacketUtil;
import dev.redline.util.Targets;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * Hits distant targets by walking the server there and back with position packets in one tick:
 * hops of {@code Step} blocks toward the target, the attack, then the same hops back. The client
 * never moves. Vanilla rejects single moves of ~10+ blocks, hence the hops.
 */
public final class TPAura extends Module {
	private final NumberSetting range = number("Range", "Max target distance, blocks", 20, 4, 100, 1);
	private final NumberSetting step = number("Step", "Blocks per position packet", 8.0, 1.0, 9.9, 0.1);
	private final NumberSetting delay = number("Delay", "Ticks between attacks", 10, 1, 100, 1);
	private final Targets targets = targets(true, true, false);

	private int cooldown;

	public TPAura() {
		super("TPAura", "Teleports to distant targets to hit them", Category.Combat, Style.Blatant);
		on(TickEvent.Post.class, e -> tick(mc.player));
	}

	private void tick(LocalPlayer player) {
		if (cooldown-- > 0) {
			return;
		}
		List<LivingEntity> found = targets.inRange(player, range.getDouble());
		if (found.isEmpty()) {
			return;
		}
		LivingEntity target = found.getFirst();
		Vec3 start = player.position();
		// Stand one block short of the target, on its side facing us.
		Vec3 toTarget = target.position().subtract(start);
		Vec3 end = target.position().subtract(toTarget.normalize());

		List<Vec3> path = path(start, end);
		Rotation aim = RotationUtil.toward(end.add(0, player.getEyeHeight(), 0), target.getBoundingBox().getCenter());
		for (int i = 0; i < path.size(); i++) {
			Vec3 p = path.get(i);
			// Arrive at the last hop already facing the target.
			PacketUtil.send(i < path.size() - 1
				? new ServerboundMovePlayerPacket.Pos(p.x, p.y, p.z, false, false)
				: new ServerboundMovePlayerPacket.PosRot(p.x, p.y, p.z, aim.yaw(), aim.pitch(), false, false));
		}
		CombatUtil.attack(target, true);
		// Back home, keep looking at it.
		CombatUtil.silentRotate(RotationUtil.toward(player.getEyePosition(), target.getBoundingBox().getCenter()));
		for (int i = path.size() - 2; i >= 0; i--) {
			Vec3 p = path.get(i);
			PacketUtil.send(new ServerboundMovePlayerPacket.Pos(p.x, p.y, p.z, false, false));
		}
		PacketUtil.send(new ServerboundMovePlayerPacket.Pos(start.x, start.y, start.z, player.onGround(), false));
		cooldown = delay.getInt();
	}

	/** Evenly spaced points from start (exclusive) to end (inclusive), at most Step apart. */
	private List<Vec3> path(Vec3 start, Vec3 end) {
		int hops = (int) Math.ceil(start.distanceTo(end) / step.getDouble());
		List<Vec3> points = new ArrayList<>();
		for (int i = 1; i <= hops; i++) {
			points.add(start.lerp(end, (double) i / hops));
		}
		return points;
	}

	@Override
	public String hudInfo() {
		return range.getInt() + "m";
	}
}
