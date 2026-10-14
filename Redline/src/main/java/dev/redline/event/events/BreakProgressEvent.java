package dev.redline.event.events;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Per-tick block breaking progress the client adds while mining (1.0 = whole block). Also checked
 * when mining starts, where {@code >= 1.0} breaks the block instantly.
 */
public final class BreakProgressEvent {
	private final BlockPos pos;
	private final BlockState state;
	private float progress;

	public BreakProgressEvent(BlockPos pos, BlockState state, float progress) {
		this.pos = pos;
		this.state = state;
		this.progress = progress;
	}

	public BlockPos pos() {
		return pos;
	}

	public BlockState state() {
		return state;
	}

	public float progress() {
		return progress;
	}

	public void setProgress(float progress) {
		this.progress = progress;
	}
}
