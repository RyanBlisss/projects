package dev.redline.event.events;

import dev.redline.event.Cancellable;
import net.minecraft.world.phys.Vec3;

/**
 * The server is changing the local player's velocity. Posted on the main thread.
 * <ul>
 *   <li>{@link Source#Motion}: {@code velocity} is the <em>new absolute</em> velocity
 *   (entity knockback, wind charges, ...).</li>
 *   <li>{@link Source#Explosion}: {@code velocity} is an impulse <em>added</em> to the current velocity.</li>
 * </ul>
 * Cancel to ignore it completely.
 */
public final class VelocityEvent extends Cancellable {
	public enum Source { Motion, Explosion }

	private final Source source;
	private Vec3 velocity;

	public VelocityEvent(Source source, Vec3 velocity) {
		this.source = source;
		this.velocity = velocity;
	}

	public Source source() {
		return source;
	}

	public Vec3 velocity() {
		return velocity;
	}

	public void setVelocity(Vec3 velocity) {
		this.velocity = velocity;
	}
}
