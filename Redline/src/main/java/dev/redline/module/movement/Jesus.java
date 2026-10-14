package dev.redline.module.movement;

import dev.redline.event.events.FluidStandEvent;
import dev.redline.event.events.PlayerUpdateEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.NumberSetting;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;

/**
 * Walk on water. Hold sneak to sink as normal.
 * <ul>
 *   <li><b>Solid</b> reuses vanilla's "stand on fluid" rule (the one striders use on lava): the fluid
 *   gets a collision surface half a block into the top fluid block and the server sees you
 *   on-ground there.</li>
 *   <li><b>Bounce</b> keeps vanilla collisions and pushes you up whenever you touch the fluid, so you
 *   bob along the surface without ever being on-ground.</li>
 * </ul>
 */
public final class Jesus extends Module {
	public enum Mode { Solid, Bounce }

	private final EnumSetting<Mode> mode = choice("Mode", "Solid: stand on the surface. Bounce: bob along it", Mode.Solid);
	private final BoolSetting lava = bool("Lava", "Also walk on lava", false);
	private final NumberSetting riseSpeed = when(() -> mode.is(Mode.Solid), number("RiseSpeed",
		"Upward speed (blocks/tick) when submerged, to get back on top", 0.11, 0.00, 1.00, 0.01));
	private final NumberSetting bounceSpeed = when(() -> mode.is(Mode.Bounce), number("BounceSpeed",
		"Upward speed (blocks/tick) applied when touching the fluid", 0.10, 0.00, 1.00, 0.01));

	public Jesus() {
		super("Jesus", "Walk on water", Category.Movement, Style.Blatant);
		on(FluidStandEvent.class, this::onFluidStand);
		on(PlayerUpdateEvent.class, e -> update(mc.player));
	}

	private void onFluidStand(FluidStandEvent event) {
		LocalPlayer player = mc.player;
		if (mode.is(Mode.Solid) && !player.isShiftKeyDown() && affects(event.fluid()) && !headInFluid(player)) {
			event.setCanStand(true);
		}
	}

	private void update(LocalPlayer player) {
		if (player.isShiftKeyDown() || !inFluid(player)) {
			return;
		}

		Vec3 velocity = player.getDeltaMovement();
		if (mode.is(Mode.Solid)) {
			if (!player.onGround()) {
				player.setDeltaMovement(velocity.x, riseSpeed.getDouble(), velocity.z);
			}
		} else {
			player.setDeltaMovement(velocity.x, bounceSpeed.getDouble(), velocity.z);
		}
	}

	private boolean affects(FluidState fluid) {
		return fluid.is(FluidTags.WATER) || lava.isOn() && fluid.is(FluidTags.LAVA);
	}

	private boolean inFluid(LocalPlayer player) {
		return player.isInWater() || lava.isOn() && player.isInLava();
	}

	/** Fully submerged players swim normally until they surface. */
	private boolean headInFluid(LocalPlayer player) {
		return player.isEyeInFluid(FluidTags.WATER) || player.isEyeInFluid(FluidTags.LAVA);
	}

	@Override
	public String hudInfo() {
		return mode.display();
	}
}
