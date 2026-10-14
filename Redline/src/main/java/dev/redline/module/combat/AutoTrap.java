package dev.redline.module.combat;

import dev.redline.util.Targets;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.LivingEntity;

import java.util.ArrayList;
import java.util.List;

/** Encases the nearest target in obsidian: feet and head on all sides, then a roof. */
public final class AutoTrap extends AutoPlaceModule {
	private final Targets targets = targets(true, false, false);

	public AutoTrap() {
		super("AutoTrap", "Traps the nearest target in obsidian");
	}

	@Override
	protected List<BlockPos> positions(LocalPlayer player) {
		List<BlockPos> list = new ArrayList<>();
		List<LivingEntity> found = targets.inRange(player, range.getDouble() + 2);
		if (found.isEmpty()) {
			return list;
		}
		BlockPos feet = found.getFirst().blockPosition();
		for (int y = 0; y <= 1; y++) {
			for (Direction side : Direction.Plane.HORIZONTAL) {
				list.add(feet.above(y).relative(side));
			}
		}
		list.add(feet.above(2));
		return list;
	}
}
