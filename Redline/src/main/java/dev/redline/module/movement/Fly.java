package dev.redline.module.movement;

import dev.redline.event.Priority;
import dev.redline.event.events.PlayerMoveEvent;
import dev.redline.event.events.PlayerUpdateEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.MoveUtil;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Abilities;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec3;

/**
 * <ul>
 *   <li><b>Vanilla</b> turns on creative-style flight client-side (the server is never told).</li>
 *   <li><b>Motion</b> sets the exact movement each tick: {@code Speed} blocks/tick horizontally,
 *   {@code VerticalSpeed} with jump/sneak, zero otherwise — no gravity, no drift.</li>
 * </ul>
 * AntiKick dips down every {@code AntiKickInterval} ticks. Vanilla servers kick after 80 ticks in
 * which you never fell more than 0.03125 blocks, so the default 0.04 every 40 ticks stays under that.
 */
public final class Fly extends Module {
	public enum Mode { Vanilla, Motion }

	private static final float VANILLA_FLY_SPEED = 0.05f;

	private final EnumSetting<Mode> mode = choice("Mode", "Vanilla: creative-style flight. Motion: exact speeds, no gravity", Mode.Motion);
	private final NumberSetting speed = when(() -> mode.is(Mode.Motion), number("Speed",
		"Horizontal speed in blocks/tick (sprinting on foot ≈ 0.28)", 1.00, 0.00, 10.00, 0.01));
	private final NumberSetting verticalSpeed = when(() -> mode.is(Mode.Motion), number("VerticalSpeed",
		"Up/down speed in blocks/tick (jump / sneak)", 0.50, 0.00, 5.00, 0.01));
	private final NumberSetting vanillaSpeed = when(() -> mode.is(Mode.Vanilla), number("VanillaSpeed",
		"Multiplier on creative flight speed", 1.00, 0.10, 20.00, 0.05));
	private final BoolSetting antiKick = bool("AntiKick", "Periodically dip down to avoid the vanilla flight kick", true);
	private final NumberSetting antiKickInterval = when(antiKick::isOn, number("AntiKickInterval", "Ticks between dips", 40, 1, 80, 1));
	private final NumberSetting antiKickDistance = when(antiKick::isOn, number("AntiKickDistance",
		"Blocks to dip down (vanilla resets its counter above 0.03125)", 0.04, 0.00, 1.00, 0.01));

	private int ticks;
	/** Flying speed before Vanilla mode changed it; restored on disable. */
	private Float savedFlySpeed;

	public Fly() {
		super("Fly", "Fly in survival", Category.Movement, Style.Blatant);
		mode.onChange(m -> restoreVanilla());
		on(PlayerUpdateEvent.class, e -> update(mc.player));
		// HIGH: set the exact movement before anything else (e.g. Speed) looks at it.
		on(PlayerMoveEvent.class, this::onMove, Priority.HIGH);
	}

	@Override
	protected void onEnable() {
		ticks = 0;
	}

	@Override
	protected void onDisable() {
		restoreVanilla();
	}

	private void update(LocalPlayer player) {
		ticks++;
		if (mode.is(Mode.Vanilla)) {
			Abilities abilities = player.getAbilities();
			if (savedFlySpeed == null) {
				savedFlySpeed = abilities.getFlyingSpeed();
			}
			abilities.flying = true;
			abilities.setFlyingSpeed(VANILLA_FLY_SPEED * vanillaSpeed.getFloat());
		} else {
			// Motion owns the movement vector; clear velocity so gravity and drift never build up.
			player.setDeltaMovement(Vec3.ZERO);
		}
	}

	private void onMove(PlayerMoveEvent event) {
		LocalPlayer player = mc.player;
		double dip = antiKick.isOn() && ticks % antiKickInterval.getInt() == 0 ? antiKickDistance.getDouble() : 0;

		if (mode.is(Mode.Motion)) {
			Vec3 direction = MoveUtil.inputDirection(player).scale(speed.getDouble());
			Input keys = player.input.keyPresses;
			double vertical = (keys.jump() ? verticalSpeed.getDouble() : 0) - (keys.shift() ? verticalSpeed.getDouble() : 0);
			event.setMovement(direction.x, vertical - dip, direction.z);
		} else if (dip > 0) {
			Vec3 m = event.movement();
			event.setMovement(m.x, m.y - dip, m.z);
		}
	}

	private void restoreVanilla() {
		LocalPlayer player = mc.player;
		if (player != null && savedFlySpeed != null) {
			Abilities abilities = player.getAbilities();
			abilities.setFlyingSpeed(savedFlySpeed);
			if (!abilities.mayfly) {
				abilities.flying = false;
			}
		}
		savedFlySpeed = null;
	}

	@Override
	public String hudInfo() {
		return mode.is(Mode.Motion) ? "Motion " + speed.display() : "Vanilla ×" + vanillaSpeed.display();
	}
}
