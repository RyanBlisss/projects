package dev.redline.module.combat;

import dev.redline.event.Priority;
import dev.redline.event.events.AttackEvent;
import dev.redline.event.events.PlayerUpdateEvent;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.PacketUtil;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPunchPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

/**
 * Makes ground attacks critical. The server grants a crit when, by its own tracking, you are
 * falling ({@code fallDistance > 0}), not on ground, not climbing/in water/riding, and <b>not sprinting</b>.
 * <ul>
 *   <li><b>Packet</b>: right before the attack packet, send a hop of {@code Height} up and back down
 *   (both off-ground) so the server sees a tiny fall. The client never moves.</li>
 *   <li><b>Jump</b>: a ground hit is held back, you jump, and the hit lands once you are falling —
 *   a real jump-crit. Gives up after {@code Timeout} ticks or if the target leaves reach.</li>
 * </ul>
 */
public final class Criticals extends Module {
	public enum Mode { Packet, Jump }

	private final EnumSetting<Mode> mode = choice("Mode", "Packet: fake a tiny hop with packets. Jump: real jump, hit while falling", Mode.Packet);
	private final NumberSetting height = when(() -> mode.is(Mode.Packet), number("Height", "Hop height in blocks", 0.0625, 0.0001, 1.0, 0.0001));
	private final BoolSetting stopSprint = bool("StopSprint",
		"Sprint attacks can't crit. Packet: tell the server you stopped for the hit. Jump: stop sprinting while the hit is held", true);
	private final NumberSetting timeout = when(() -> mode.is(Mode.Jump), number("Timeout", "Give up on a held hit after this many ticks", 15, 5, 40, 1));

	private boolean resumeSprint;

	// Jump mode: the hit waiting for the fall.
	private Entity pendingTarget;
	private int pendingTicks;
	private boolean attacking;

	public Criticals() {
		super("Criticals", "Turns ground hits into critical hits", Category.Combat, Style.Blatant);
		on(AttackEvent.Pre.class, this::beforeAttack);
		on(AttackEvent.Post.class, e -> afterAttack());
		on(TickEvent.Pre.class, e -> tickPending(mc.player));
		// After Sprint (NORMAL) so a held jump-crit isn't re-sprinted mid-air.
		on(PlayerUpdateEvent.class, e -> {
			if (pendingTarget != null && stopSprint.isOn()) {
				mc.player.setSprinting(false);
			}
		}, Priority.LOW);
	}

	@Override
	protected void onEnable() {
		pendingTarget = null;
	}

	private static boolean canCrit(LocalPlayer player) {
		return !player.isInWater() && !player.isInLava() && !player.onClimbable() && !player.isPassenger();
	}

	private void beforeAttack(AttackEvent.Pre event) {
		if (attacking) {
			return; // our own delayed hit
		}
		LocalPlayer player = mc.player;
		if (!(event.target() instanceof LivingEntity) || !canCrit(player)) {
			return;
		}

		if (mode.is(Mode.Jump)) {
			if (!player.onGround()) {
				pendingTarget = null; // already airborne: a hit happened anyway, nothing to hold
				return;
			}
			// Hold this hit, jump, deliver it on the way down.
			event.cancel();
			pendingTarget = event.target();
			pendingTicks = 0;
			if (stopSprint.isOn()) {
				player.setSprinting(false);
			}
			player.jumpFromGround();
			return;
		}

		if (!player.onGround()) {
			return;
		}
		if (stopSprint.isOn() && player.isSprinting()) {
			PacketUtil.send(new ServerboundPlayerCommandPacket(player, ServerboundPlayerCommandPacket.Action.STOP_SPRINTING));
			resumeSprint = true;
		}
		double x = player.getX(), y = player.getY(), z = player.getZ();
		boolean collision = player.horizontalCollision;
		PacketUtil.send(new ServerboundMovePlayerPacket.Pos(x, y + height.getDouble(), z, false, collision));
		PacketUtil.send(new ServerboundMovePlayerPacket.Pos(x, y, z, false, collision));
	}

	private void tickPending(LocalPlayer player) {
		if (pendingTarget == null) {
			return;
		}
		if (++pendingTicks > timeout.getInt() || !pendingTarget.isAlive()
			|| !player.isWithinEntityInteractionRange(pendingTarget, 0)) {
			pendingTarget = null;
			return;
		}
		boolean falling = !player.onGround() && player.getDeltaMovement().y < 0 && player.fallDistance > 0;
		if (!falling) {
			return;
		}

		// Deliver it exactly like a vanilla click: attack packet, swing, punch packet.
		Entity target = pendingTarget;
		pendingTarget = null;
		attacking = true;
		try {
			mc.gameMode.attack(player, target);
			player.swing(InteractionHand.MAIN_HAND, player.getMainHandItem().getAttackAnimation(), false);
			PacketUtil.send(ServerboundPunchPacket.INSTANCE);
		} finally {
			attacking = false;
		}
	}

	private void afterAttack() {
		if (resumeSprint) {
			PacketUtil.send(new ServerboundPlayerCommandPacket(mc.player, ServerboundPlayerCommandPacket.Action.START_SPRINTING));
			resumeSprint = false;
		}
	}

	@Override
	public String hudInfo() {
		return mode.is(Mode.Jump) ? "Jump" : "Packet " + height.display();
	}
}
