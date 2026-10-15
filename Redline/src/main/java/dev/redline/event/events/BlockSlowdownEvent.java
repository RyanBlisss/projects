package dev.redline.event.events;

import dev.redline.event.Cancellable;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Block slowdowns for the local player.
 * <ul>
 *   <li>{@link Stuck}: entering cobweb, sweet berry bush or powder snow — cancel to not get stuck.</li>
 *   <li>{@link Speed}: the ground's speed factor (soul sand, honey ≈ 0.4; normal 1.0).</li>
 * </ul>
 */
public final class BlockSlowdownEvent {
	private BlockSlowdownEvent() {
	}

	public static final class Stuck extends Cancellable {
		private final BlockState state;

		public Stuck(BlockState state) {
			this.state = state;
		}

		public BlockState state() {
			return state;
		}
	}

	public static final class Speed {
		private float factor;

		public Speed(float factor) {
			this.factor = factor;
		}

		public float factor() {
			return factor;
		}

		public void setFactor(float factor) {
			this.factor = factor;
		}
	}
}
