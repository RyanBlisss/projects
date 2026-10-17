package dev.redline.module.render;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;

/** Shared colors for render modules: players blue, hostile mobs red, everything else green. */
final class RenderTargets {
	static final int PLAYER = 0xFF4A9BE0;
	static final int HOSTILE = 0xFFE0533F;
	static final int PASSIVE = 0xFF6FBF73;

	private RenderTargets() {
	}

	static int colorOf(Entity entity) {
		if (entity instanceof Player) {
			return PLAYER;
		}
		return entity instanceof Enemy ? HOSTILE : PASSIVE;
	}

	static int withAlpha(int argb, float alpha) {
		return (Math.round(Math.clamp(alpha, 0f, 1f) * 255) << 24) | (argb & 0xFFFFFF);
	}
}
