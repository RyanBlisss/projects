package dev.redline.module.combat;

import dev.redline.event.events.EdgeSafetyEvent;
import dev.redline.event.events.PlayerUpdateEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.NumberSetting;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/**
 * Keeps you out of the void.
 * <ul>
 *   <li><b>Ghost</b>: sneak-style edge protection, but only at edges with nothing below you — you
 *   simply stop at the brink, like a careful player.</li>
 *   <li><b>Blatant</b>: once you're already falling into the void, either bounce back up ({@code Motion})
 *   or snap back to where you last stood ({@code Rescue}).</li>
 * </ul>
 */
public final class AntiVoid extends Module {
	public enum Mode { Motion, Rescue }

	private final EnumSetting<Mode> mode = blatantOnly(choice("Mode", "Motion: bounce upward. Rescue: teleport to your last safe position", Mode.Motion));
	private final NumberSetting fallDistance = blatantOnly(number("FallDistance", "Act after falling this far into the void", 3.0, 0.5, 30.0, 0.5));
	private final NumberSetting bounce = blatantOnly(number("Bounce", "Motion: upward speed, blocks/tick", 0.42, 0.10, 2.00, 0.01));

	private Vec3 lastSafe;

	public AntiVoid() {
		super("AntiVoid", "Prevents falling into the void", Category.Combat, Style.Ghost, Style.Blatant);
		on(EdgeSafetyEvent.class, e -> {
			if (style() == Style.Ghost && voidBelow(mc.player, 0.6)) {
				e.setSafe(true);
			}
		});
		on(PlayerUpdateEvent.class, e -> tick(mc.player));
	}

	private void tick(LocalPlayer player) {
		if (player.onGround()) {
			lastSafe = player.position();
			return;
		}
		if (style() != Style.Blatant || player.fallDistance < fallDistance.getDouble() || !voidBelow(player, 0)) {
			return;
		}
		if (mode.is(Mode.Rescue) && lastSafe != null) {
			player.setPos(lastSafe);
			player.setDeltaMovement(Vec3.ZERO);
			player.resetFallDistance();
		} else {
			Vec3 v = player.getDeltaMovement();
			player.setDeltaMovement(v.x, bounce.getDouble(), v.z);
		}
	}

	/** No solid block between the player (looked ahead by {@code ahead} in walking direction) and the world bottom. */
	private boolean voidBelow(LocalPlayer player, double ahead) {
		Vec3 motion = player.getDeltaMovement();
		double len = Math.max(1e-4, motion.horizontalDistance());
		double x = player.getX() + motion.x / len * ahead * (motion.horizontalDistanceSqr() > 1e-6 ? 1 : 0);
		double z = player.getZ() + motion.z / len * ahead * (motion.horizontalDistanceSqr() > 1e-6 ? 1 : 0);
		int minY = mc.level.getMinY();
		for (int y = (int) Math.floor(player.getY()) - 1; y >= minY; y--) {
			BlockPos pos = BlockPos.containing(x, y, z);
			if (!mc.level.getBlockState(pos).getCollisionShape(mc.level, pos).isEmpty()) {
				return false;
			}
		}
		return true;
	}

	@Override
	public String hudInfo() {
		return style() == Style.Ghost ? "Edge" : mode.display();
	}
}
