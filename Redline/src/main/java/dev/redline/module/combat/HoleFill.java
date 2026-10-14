package dev.redline.module.combat;

import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.Targets;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;

/**
 * Fills "safe holes" — 1×1 air pockets walled by obsidian/bedrock on four sides and below — so
 * opponents can't hide in them from crystals.
 */
public final class HoleFill extends AutoPlaceModule {
	private final BoolSetting nearTargets = bool("NearTargets", "Only fill holes close to a target", true);
	private final NumberSetting targetDistance = when(nearTargets::isOn, number("TargetDistance", "Max hole distance from a target, blocks", 3.0, 1.0, 8.0, 0.5));
	private final Targets targets = targets(true, false, false);

	public HoleFill() {
		super("HoleFill", "Fills safe holes near enemies");
	}

	@Override
	protected List<BlockPos> positions(LocalPlayer player) {
		List<BlockPos> holes = new ArrayList<>();
		List<LivingEntity> enemies = nearTargets.isOn() ? targets.inRange(player, range.getDouble() + targetDistance.getDouble()) : List.of();
		if (nearTargets.isOn() && enemies.isEmpty()) {
			return holes;
		}
		int r = (int) Math.ceil(range.getDouble());
		BlockPos origin = player.blockPosition();
		for (BlockPos pos : BlockPos.betweenClosed(origin.offset(-r, -r, -r), origin.offset(r, r, r))) {
			if (!isHole(pos)) {
				continue;
			}
			if (nearTargets.isOn() && enemies.stream().noneMatch(e -> e.blockPosition().distSqr(pos) <= targetDistance.getDouble() * targetDistance.getDouble())) {
				continue;
			}
			if (!pos.equals(player.blockPosition())) {
				holes.add(pos.immutable());
			}
		}
		return holes;
	}

	private boolean isHole(BlockPos pos) {
		if (!mc.level.getBlockState(pos).isAir() || !mc.level.getBlockState(pos.above()).isAir()) {
			return false;
		}
		if (!isBlastProof(pos.below())) {
			return false;
		}
		for (Direction side : Direction.Plane.HORIZONTAL) {
			if (!isBlastProof(pos.relative(side))) {
				return false;
			}
		}
		return true;
	}

	private boolean isBlastProof(BlockPos pos) {
		BlockState state = mc.level.getBlockState(pos);
		return state.is(Blocks.OBSIDIAN) || state.is(Blocks.BEDROCK) || state.is(Blocks.CRYING_OBSIDIAN) || state.is(Blocks.RESPAWN_ANCHOR);
	}
}
