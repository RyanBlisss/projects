package dev.redline.module.movement;

import dev.redline.event.events.EdgeSafetyEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.NumberSetting;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** Keeps you from walking off block edges without sneaking — vanilla's sneak edge protection, always on. */
public final class SafeWalk extends Module {
	private final NumberSetting minDrop = number("MinDrop", "Only stop at edges with at least this many blocks of drop", 1, 1, 64, 1);
	private final NumberSetting lookahead = number("Lookahead", "How far ahead of you to check for the drop, blocks", 0.4, 0.1, 2.0, 0.05);

	public SafeWalk() {
		super("SafeWalk", "Never walk off edges", Category.Movement, Style.Ghost);
		on(EdgeSafetyEvent.class, e -> {
			if (mc.player.onGround() && dropAhead(mc.player) >= minDrop.getInt()) {
				e.setSafe(true);
			}
		});
	}

	/** Air blocks below the spot you're walking toward, counted down to {@code MinDrop}. */
	private int dropAhead(LocalPlayer player) {
		Vec3 v = player.getDeltaMovement();
		double len = Math.max(1e-4, v.horizontalDistance());
		double x = player.getX() + v.x / len * lookahead.getDouble();
		double z = player.getZ() + v.z / len * lookahead.getDouble();
		int y = (int) Math.floor(player.getY()) - 1;
		int drop = 0;
		while (drop < minDrop.getInt()) {
			BlockPos pos = BlockPos.containing(x, y - drop, z);
			if (!mc.level.getBlockState(pos).getCollisionShape(mc.level, pos).isEmpty()) {
				break;
			}
			drop++;
		}
		return drop;
	}

	@Override
	public String hudInfo() {
		return minDrop.getInt() > 1 ? "≥" + minDrop.getInt() : null;
	}
}
