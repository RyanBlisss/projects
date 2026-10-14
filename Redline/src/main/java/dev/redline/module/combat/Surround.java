package dev.redline.module.combat;

import dev.redline.setting.BoolSetting;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.List;

/** Boxes your feet in with obsidian (the four sides, plus the floor if it's missing). */
public final class Surround extends AutoPlaceModule {
	private final BoolSetting onlyOnGround = bool("OnlyOnGround", "Pause while airborne", true);

	public Surround() {
		super("Surround", "Surrounds your feet with obsidian");
	}

	@Override
	protected List<BlockPos> positions(LocalPlayer player) {
		List<BlockPos> list = new ArrayList<>();
		if (onlyOnGround.isOn() && !player.onGround()) {
			return list;
		}
		BlockPos feet = BlockPos.containing(player.getX(), player.getY() + 0.2, player.getZ());
		list.add(feet.below());
		for (Direction side : Direction.Plane.HORIZONTAL) {
			list.add(feet.relative(side));
		}
		return list;
	}
}
