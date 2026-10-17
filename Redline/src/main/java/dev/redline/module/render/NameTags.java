package dev.redline.module.render;

import dev.redline.event.events.RenderWorldEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.gizmos.TextGizmo;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/** Bigger nametags for players, visible through walls, with health and distance. */
public final class NameTags extends Module {
	private final NumberSetting scale = number("Scale", "Text size", 0.6, 0.2, 3.0, 0.05);
	private final BoolSetting health = bool("Health", "Show health", true);
	private final BoolSetting distance = bool("Distance", "Show distance", true);
	private final NumberSetting range = number("Range", "Only within this distance, blocks", 64, 4, 256, 1);

	public NameTags() {
		super("NameTags", "Bigger nametags with health, through walls", Category.Render, Style.Ghost);
		on(RenderWorldEvent.class, this::render);
	}

	private void render(RenderWorldEvent event) {
		if (mc.player == null) {
			return;
		}
		for (Player player : mc.level.players()) {
			if (player == mc.player || player.distanceToSqr(mc.player) > range.getDouble() * range.getDouble()) {
				continue;
			}
			StringBuilder text = new StringBuilder(player.getGameProfile().name());
			if (health.isOn()) {
				text.append("  ").append(String.format(java.util.Locale.ROOT, "%.1f♥", player.getHealth() + player.getAbsorptionAmount()));
			}
			if (distance.isOn()) {
				text.append("  ").append(Math.round(player.distanceTo(mc.player))).append('m');
			}
			Vec3 at = player.getPosition(event.partialTick()).add(0, player.getBbHeight() + 0.5, 0);
			Gizmos.billboardText(text.toString(), at, TextGizmo.Style.forColorAndCentered(RenderTargets.PLAYER).withScale(scale.getFloat()))
				.setAlwaysOnTop();
		}
	}
}
