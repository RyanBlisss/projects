package dev.redline.module.combat;

import dev.redline.event.Priority;
import dev.redline.event.events.PlayerMoveEvent;
import dev.redline.event.events.PlayerUpdateEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.rotation.Rotation;
import dev.redline.rotation.RotationUtil;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.MoveUtil;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec3;

/**
 * Elytra flight without fireworks, while gliding.
 * <ul>
 *   <li><b>Control</b>: exact speeds — WASD at {@code Speed}, jump/sneak at {@code VerticalSpeed},
 *   otherwise a slow {@code Glide} sink. No momentum.</li>
 *   <li><b>Boost</b>: keeps vanilla gliding but adds {@code Acceleration} along your look direction
 *   every tick, up to {@code MaxSpeed} — like an endless firework.</li>
 * </ul>
 */
public final class ElytraFly extends Module {
	public enum Mode { Control, Boost }

	private final EnumSetting<Mode> mode = choice("Mode", "Control: exact speeds. Boost: accelerate along your view", Mode.Control);
	private final NumberSetting speed = when(() -> mode.is(Mode.Control), number("Speed", "Horizontal speed, blocks/tick", 1.50, 0.10, 10.00, 0.01));
	private final NumberSetting verticalSpeed = when(() -> mode.is(Mode.Control), number("VerticalSpeed", "Up/down speed, blocks/tick", 0.50, 0.00, 5.00, 0.01));
	private final NumberSetting glide = when(() -> mode.is(Mode.Control), number("Glide", "Sink speed with no input, blocks/tick", 0.00, 0.00, 1.00, 0.01));
	private final NumberSetting acceleration = when(() -> mode.is(Mode.Boost), number("Acceleration", "Added speed per tick", 0.05, 0.01, 1.00, 0.01));
	private final NumberSetting maxSpeed = when(() -> mode.is(Mode.Boost), number("MaxSpeed", "Speed cap, blocks/tick", 3.00, 0.50, 10.00, 0.05));

	public ElytraFly() {
		super("ElytraFly", "Fly with an elytra without fireworks", Category.Combat, Style.Blatant);
		on(PlayerUpdateEvent.class, e -> update(mc.player));
		on(PlayerMoveEvent.class, this::onMove, Priority.HIGH);
	}

	private void update(LocalPlayer player) {
		if (!player.isFallFlying()) {
			return;
		}
		if (mode.is(Mode.Control)) {
			player.setDeltaMovement(Vec3.ZERO);
			return;
		}
		Vec3 look = RotationUtil.direction(new Rotation(player.getYRot(), player.getXRot()));
		Vec3 v = player.getDeltaMovement().add(look.scale(acceleration.getDouble()));
		if (v.length() > maxSpeed.getDouble()) {
			v = v.normalize().scale(maxSpeed.getDouble());
		}
		player.setDeltaMovement(v);
	}

	private void onMove(PlayerMoveEvent event) {
		LocalPlayer player = mc.player;
		if (!player.isFallFlying() || !mode.is(Mode.Control)) {
			return;
		}
		Vec3 dir = MoveUtil.inputDirection(player).scale(speed.getDouble());
		Input keys = player.input.keyPresses;
		double y = keys.jump() ? verticalSpeed.getDouble() : keys.shift() ? -verticalSpeed.getDouble() : -glide.getDouble();
		event.setMovement(dir.x, y, dir.z);
	}

	@Override
	public String hudInfo() {
		return mode.is(Mode.Control) ? "Control " + speed.display() : "Boost";
	}
}
