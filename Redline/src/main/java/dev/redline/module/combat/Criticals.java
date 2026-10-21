package dev.redline.module.combat;

import dev.redline.event.events.AttackEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.PacketUtil;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.world.entity.LivingEntity;

/**
 * Makes ground attacks critical. The server grants a crit when, by its own tracking, you are
 * falling ({@code fallDistance > 0}), not on ground, not climbing/in water/riding, and <b>not sprinting</b>.
 * <p>
 * Right before the attack packet, a hop of {@code Height} up and back down (both off-ground) is sent so the
 * server sees a tiny fall; the client never moves. {@code StopSprint} tells the server you stopped sprinting
 * for the hit (sprint attacks can't crit) and resumes right after.
 * <p>
 * Blatant only, on purpose: those extra movement packets are exactly what movement checks catch (Flatline
 * flags Timer, GroundSpoof, Simulation and post-movement packets for them). A crit you can make without any
 * of that is simply hitting while you fall — hold your jump key, or use KillAura/TriggerBot's
 * {@code CritTiming}.
 */
public final class Criticals extends Module {
	private final NumberSetting height = number("Height", "Hop height in blocks", 0.0625, 0.0001, 1.0, 0.0001);
	private final BoolSetting stopSprint = bool("StopSprint",
		"Sprint attacks can't crit: tell the server you stopped sprinting for the hit", true);

	private boolean resumeSprint;

	public Criticals() {
		super("Criticals", "Turns ground hits into critical hits with fake hop packets", Category.Combat, Style.Blatant);
		on(AttackEvent.Pre.class, this::beforeAttack);
		on(AttackEvent.Post.class, e -> afterAttack());
	}

	private void beforeAttack(AttackEvent.Pre event) {
		LocalPlayer player = mc.player;
		if (!(event.target() instanceof LivingEntity) || player.isInWater() || player.isInLava() || player.onClimbable()
			|| player.isPassenger() || !player.onGround()) {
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

	private void afterAttack() {
		if (resumeSprint) {
			PacketUtil.send(new ServerboundPlayerCommandPacket(mc.player, ServerboundPlayerCommandPacket.Action.START_SPRINTING));
			resumeSprint = false;
		}
	}

	@Override
	protected void onDisable() {
		resumeSprint = false;
	}

	@Override
	public String hudInfo() {
		return "Packet " + height.display();
	}
}
