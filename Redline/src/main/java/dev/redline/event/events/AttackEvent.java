package dev.redline.event.events;

import dev.redline.event.Cancellable;
import net.minecraft.world.entity.Entity;

/** Brackets {@code MultiPlayerGameMode.attack}, for manual clicks and KillAura alike. */
public final class AttackEvent {
	private AttackEvent() {
	}

	/** Before the attack packet is sent. Packets sent here arrive at the server first. Cancel to skip the attack. */
	public static final class Pre extends Cancellable {
		private final Entity target;

		public Pre(Entity target) {
			this.target = target;
		}

		public Entity target() {
			return target;
		}
	}

	/** After the attack packet was sent and the client applied the hit. */
	public record Post(Entity target) {
	}
}
