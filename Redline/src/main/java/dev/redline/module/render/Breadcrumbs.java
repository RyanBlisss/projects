package dev.redline.module.render;

import dev.redline.event.events.RenderWorldEvent;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.NumberSetting;
import dev.redline.ui.click.Glass;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;

/** A trail of where you've walked, fading out with age. */
public final class Breadcrumbs extends Module {
	private final NumberSetting lifetime = number("Lifetime", "How long a stretch of trail stays, seconds", 15, 1, 300, 1);
	private final NumberSetting spacing = number("Spacing", "Distance between trail points, blocks", 0.3, 0.05, 2.0, 0.05);
	private final NumberSetting lineWidth = number("LineWidth", "Trail thickness", 2.0, 0.5, 6.0, 0.5);

	private record Crumb(Vec3 position, long time) {
	}

	private final Deque<Crumb> trail = new ArrayDeque<>();

	public Breadcrumbs() {
		super("Breadcrumbs", "Draws a trail where you've walked", Category.Render, Style.Ghost);
		on(TickEvent.Post.class, e -> record());
		on(RenderWorldEvent.class, e -> render());
	}

	@Override
	protected void onEnable() {
		trail.clear();
	}

	private void record() {
		if (mc.player == null) {
			return;
		}
		Vec3 here = mc.player.position().add(0, 0.05, 0);
		if (trail.isEmpty() || trail.getLast().position().distanceTo(here) >= spacing.getDouble()) {
			trail.addLast(new Crumb(here, System.currentTimeMillis()));
		}
		long cutoff = System.currentTimeMillis() - lifetime.getInt() * 1000L;
		while (!trail.isEmpty() && trail.getFirst().time() < cutoff) {
			trail.removeFirst();
		}
	}

	private void render() {
		long now = System.currentTimeMillis();
		double life = lifetime.getInt() * 1000.0;
		Crumb previous = null;
		for (Iterator<Crumb> it = trail.iterator(); it.hasNext(); ) {
			Crumb crumb = it.next();
			if (previous != null && previous.position().distanceTo(crumb.position()) < 4) { // skip teleports
				float alpha = (float) Math.clamp(1 - (now - crumb.time()) / life, 0.1, 1);
				Gizmos.line(previous.position(), crumb.position(), RenderTargets.withAlpha(Glass.ACCENT, alpha), lineWidth.getFloat());
			}
			previous = crumb;
		}
	}
}
