package dev.redline.module.render;

import dev.redline.event.events.EntityGlowEvent;
import dev.redline.event.events.RenderWorldEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.Targets;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Shows players and mobs through walls: a box around each (players blue, hostiles red, others green), the
 * vanilla glowing outline, or both.
 */
public final class ESP extends Module {
	public enum Mode { Box, Glow, Both }

	private final EnumSetting<Mode> mode = choice("Mode", "Box: an outline box. Glow: vanilla's glowing outline. Both", Mode.Box);
	private final NumberSetting range = number("Range", "Only within this distance, blocks", 64, 4, 256, 1);
	private final NumberSetting lineWidth = number("LineWidth", "Box line thickness", 2.0, 0.5, 6.0, 0.5);
	private final NumberSetting fill = number("Fill", "Box fill opacity, % (0 = outline only)", 0, 0, 100, 1);
	private final Targets targets = targets(true, true, false);

	public ESP() {
		super("ESP", "Shows players and mobs through walls", Category.Render, Style.Ghost);
		on(RenderWorldEvent.class, this::render);
		on(EntityGlowEvent.class, e -> {
			if (!mode.is(Mode.Box) && shown(e.entity())) {
				e.setGlowing(true);
			}
		});
	}

	private boolean shown(Entity entity) {
		return entity instanceof LivingEntity && entity != mc.player && targets.accepts(mc.player, entity)
			&& entity.distanceToSqr(mc.player) <= range.getDouble() * range.getDouble();
	}

	private void render(RenderWorldEvent event) {
		if (mode.is(Mode.Glow) || mc.player == null) {
			return;
		}
		for (Entity entity : mc.level.entitiesForRendering()) {
			if (!shown(entity)) {
				continue;
			}
			// Box at this frame's position (between ticks), so it moves smoothly with the entity.
			Vec3 at = entity.getPosition(event.partialTick());
			AABB box = entity.getBoundingBox().move(at.subtract(entity.position()));
			int color = RenderTargets.colorOf(entity);
			GizmoStyle style = fill.getDouble() > 0
				? GizmoStyle.strokeAndFill(color, lineWidth.getFloat(), RenderTargets.withAlpha(color, fill.getFloat() / 100))
				: GizmoStyle.stroke(color, lineWidth.getFloat());
			Gizmos.cuboid(box, style).setAlwaysOnTop();
		}
	}

	@Override
	public String hudInfo() {
		return mode.display();
	}
}
