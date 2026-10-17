package dev.redline.module.combat;

import dev.redline.Redline;
import dev.redline.event.Priority;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.rotation.Rotation;
import dev.redline.rotation.RotationUtil;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.CombatUtil;
import dev.redline.util.InventoryUtil;
import dev.redline.util.Placer;
import dev.redline.util.Targets;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Keeps cobwebs working: when water (or lava) sits right above a cobweb — someone washing their way out —
 * it's scooped up with an empty bucket. Out of empty buckets, a cobweb is placed into the fluid instead
 * (it replaces the source block).
 * <ul>
 *   <li>{@code Where} NearTargets: only webs within {@code TargetRadius} of a target (the enemy you webbed).
 *   Anywhere: every web in range. {@code SkipOwn} leaves the web you're standing in alone.</li>
 *   <li><b>Ghost</b>: the head turns at {@code AimSpeed} (silently), acting once the look ray really hits
 *   the fluid; with line of sight only. <b>Blatant</b>: instant.</li>
 * </ul>
 */
public final class AutoDrain extends Module {
	public enum Where { NearTargets, Anywhere }

	private final BoolSetting water = bool("Water", "Drain water above cobwebs", true);
	private final BoolSetting lava = bool("Lava", "Drain lava above cobwebs", false);
	private final EnumSetting<Where> where = choice("Where", "NearTargets: only webs next to a target. Anywhere: every web in range", Where.NearTargets);
	private final NumberSetting targetRadius = when(() -> where.is(Where.NearTargets),
		number("TargetRadius", "NearTargets: web within this distance of a target, blocks", 2.0, 0.5, 6.0, 0.5));
	private final NumberSetting range = number("Range", "Max reach to the fluid, blocks (vanilla 4.50)", 4.5, 1.0, 6.0, 0.1);
	private final BoolSetting skipOwn = bool("SkipOwn", "Ignore the cobweb you're standing in (your own way out)", true);
	private final BoolSetting placeWeb = bool("PlaceWeb", "No empty bucket left: place a cobweb into the fluid instead", true);
	private final NumberSetting delay = number("Delay", "Ticks between actions", 2, 0, 20, 1);
	private final BoolSetting swing = bool("Swing", "Swing when placing", true);
	private final NumberSetting aimSpeed = ghostOnly(number("AimSpeed", "Head turn per tick (server-side), degrees", 40, 5, 180, 1));
	private final Targets targets = targets(true, false, false);

	private int wait;

	public AutoDrain() {
		super("AutoDrain", "Scoops water/lava off cobwebs, or webs it over", Category.Combat, Style.Ghost, Style.Blatant);
		targets.settings().forEach(s -> s.visibleWhen(() -> where.is(Where.NearTargets)));
		on(TickEvent.Pre.class, e -> tick(mc.player));
	}

	@Override
	protected void onEnable() {
		wait = 0;
	}

	private void tick(LocalPlayer player) {
		if (wait > 0) {
			wait--;
			return;
		}
		if (mc.gui.screen() != null || player.isUsingItem()) {
			return;
		}
		BlockPos fluid = findFluid(player);
		if (fluid == null) {
			return;
		}
		int bucket = InventoryUtil.findHotbar(stack -> stack.is(Items.BUCKET));
		if (bucket >= 0) {
			Rotation aim = scoopRotation(player, fluid);
			if (aim == null) {
				return;
			}
			Rotation head = aim;
			if (style() == Style.Ghost) {
				head = CombatUtil.silentTurn(aim, aimSpeed.getFloat());
				if (!looksAt(player, head, fluid)) {
					return; // still turning
				}
			} else {
				Redline.rotations().request(aim, Priority.HIGH);
			}
			CombatUtil.throwFromSlot(bucket, head); // a bucket "use" along the head rotation scoops the source
			wait = delay.getInt();
			return;
		}
		if (placeWeb.isOn() && InventoryUtil.findHotbar(stack -> stack.is(Items.COBWEB)) >= 0) {
			Placer.Result result = Placer.place(fluid, stack -> stack.is(Items.COBWEB), style(), range.getDouble(), swing.isOn(), aimSpeed.getFloat());
			if (result == Placer.Result.Placed) {
				wait = delay.getInt();
			}
		}
	}

	/** The nearest fluid source sitting on a cobweb that we should drain. */
	private BlockPos findFluid(LocalPlayer player) {
		Vec3 eye = player.getEyePosition();
		int r = (int) Math.ceil(range.getDouble()) + 1;
		BlockPos center = BlockPos.containing(eye);
		BlockPos own = player.blockPosition();
		List<LivingEntity> near = where.is(Where.NearTargets) ? targets.inRange(player, range.getDouble() + targetRadius.getDouble() + 2) : List.of();
		BlockPos best = null;
		double bestDistance = Double.MAX_VALUE;
		for (BlockPos pos : BlockPos.betweenClosed(center.offset(-r, -r, -r), center.offset(r, r, r))) {
			if (!mc.level.getBlockState(pos).is(Blocks.COBWEB) || (skipOwn.isOn() && (pos.equals(own) || pos.equals(own.above())))) {
				continue;
			}
			BlockPos above = pos.above();
			FluidState state = mc.level.getFluidState(above);
			if (!state.isSource() || !(water.isOn() && state.is(FluidTags.WATER) || lava.isOn() && state.is(FluidTags.LAVA))) {
				continue;
			}
			double distance = Vec3.atCenterOf(above).distanceTo(eye);
			if (distance > range.getDouble() + 0.5 || distance >= bestDistance) {
				continue;
			}
			if (where.is(Where.NearTargets) && near.stream().noneMatch(t -> t.getBoundingBox().distanceToSqr(Vec3.atCenterOf(pos)) <= targetRadius.getDouble() * targetRadius.getDouble())) {
				continue;
			}
			best = above.immutable();
			bestDistance = distance;
		}
		return best;
	}

	/** A rotation whose look ray hits the fluid source first (the cobweb's outline below would block it). */
	private Rotation scoopRotation(LocalPlayer player, BlockPos fluid) {
		Vec3 eye = player.getEyePosition();
		Vec3 c = Vec3.atCenterOf(fluid);
		Vec3[] points = {c.add(0, 0.35, 0), c, c.add(0.4, 0, 0), c.add(-0.4, 0, 0), c.add(0, 0, 0.4), c.add(0, 0, -0.4), c.add(0, -0.3, 0)};
		for (Vec3 point : points) {
			Rotation rotation = RotationUtil.toward(eye, point);
			if (looksAt(player, rotation, fluid)) {
				return rotation;
			}
		}
		return null;
	}

	/** What a bucket would scoop along {@code rotation}: vanilla's look ray, outlines + source fluids only. */
	private boolean looksAt(LocalPlayer player, Rotation rotation, BlockPos fluid) {
		Vec3 eye = player.getEyePosition();
		Vec3 end = eye.add(RotationUtil.direction(rotation).scale(Math.min(range.getDouble(), player.blockInteractionRange())));
		HitResult hit = mc.level.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.SOURCE_ONLY, player));
		return hit instanceof BlockHitResult block && hit.getType() == HitResult.Type.BLOCK && block.getBlockPos().equals(fluid);
	}

	@Override
	public String hudInfo() {
		return water.isOn() && lava.isOn() ? "Both" : lava.isOn() ? "Lava" : "Water";
	}
}
