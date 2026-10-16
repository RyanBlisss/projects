package dev.redline.module.combat;

import dev.redline.setting.BoolSetting;
import dev.redline.util.BlockUtil;
import dev.redline.util.Targets;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;

/**
 * Webs the nearest target: a cobweb at its feet, and on the block it's about to land on when it's in
 * the air. {@code OnlyFalling} waits until the target is falling — e.g. a mace player diving at you.
 */
public final class AutoWeb extends AutoPlaceModule {
	private final BoolSetting onlyFalling = bool("OnlyFalling", "Only web targets that are falling", false);
	private final Targets targets = targets(true, false, false);

	public AutoWeb() {
		super("AutoWeb", "Places cobwebs on targets");
	}

	@Override
	protected boolean isPlaceable(ItemStack stack) {
		return stack.is(Items.COBWEB);
	}

	@Override
	protected List<BlockPos> positions(LocalPlayer player) {
		List<BlockPos> list = new ArrayList<>();
		List<LivingEntity> found = targets.inRange(player, range.getDouble() + 2);
		if (found.isEmpty()) {
			return list;
		}
		LivingEntity target = found.getFirst();
		boolean falling = target.getY() < target.yo - 0.01;
		if (onlyFalling.isOn() && !falling) {
			return list;
		}
		BlockPos feet = target.blockPosition();
		list.add(feet);
		// In the air: also where it will land (the first free block above the ground below it).
		BlockPos below = feet.below();
		for (int i = 0; i < 4 && BlockUtil.isReplaceable(mc.level, below); i++) {
			if (!BlockUtil.isReplaceable(mc.level, below.below())) {
				list.add(below);
				break;
			}
			below = below.below();
		}
		return list;
	}

	@Override
	public String hudInfo() {
		return onlyFalling.isOn() ? "Falling" : null;
	}
}
