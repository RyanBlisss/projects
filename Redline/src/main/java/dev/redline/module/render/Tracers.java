package dev.redline.module.render;

import dev.redline.event.events.RenderWorldEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.Targets;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/** Lines from the middle of your view to players and mobs (players blue, hostiles red, others green). */
public final class Tracers extends Module {
	public enum Point { Feet, Body, Head }

	private final EnumSetting<Point> to = choice("To", "Where on the entity the line ends", Point.Body);
	private final NumberSetting range = number("Range", "Only within this distance, blocks", 64, 4, 256, 1);
	private final NumberSetting lineWidth = number("LineWidth", "Line thickness", 1.5, 0.5, 6.0, 0.5);
	private final Targets targets = targets(true, false, false);

	public Tracers() {
		super("Tracers", "Lines to players and mobs", Category.Render, Style.Ghost);
		on(RenderWorldEvent.class, this::render);
	}

	private void render(RenderWorldEvent event) {
		if (mc.player == null) {
			return;
		}
		// Start just in front of the camera, so the line comes out of the crosshair.
		Vec3 start = event.camera().position().add(new Vec3(event.camera().forwardVector()).scale(0.5));
		for (Entity entity : mc.level.entitiesForRendering()) {
			if (!(entity instanceof LivingEntity) || entity == mc.player || !targets.accepts(mc.player, entity)
				|| entity.distanceToSqr(mc.player) > range.getDouble() * range.getDouble()) {
				continue;
			}
			Vec3 at = entity.getPosition(event.partialTick());
			double height = switch (to.get()) {
				case Feet -> 0;
				case Body -> entity.getBbHeight() / 2;
				case Head -> entity.getEyeHeight();
			};
			Gizmos.line(start, at.add(0, height, 0), RenderTargets.colorOf(entity), lineWidth.getFloat()).setAlwaysOnTop();
		}
	}
}
