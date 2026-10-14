package dev.redline.module.world;

import dev.redline.Redline;
import dev.redline.event.Priority;
import dev.redline.event.events.RenderWorldEvent;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.rotation.RotationUtil;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.setting.StringSetting;
import dev.redline.ui.Theme;
import dev.redline.util.BlockUtil;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Breaks every block around you within {@code Radius} (eyes to block center).
 * Survival: mines the nearest block at normal speed, one at a time. Creative: up to {@code PerTick}
 * blocks instantly each tick.
 */
public final class Nuker extends Module {
	public enum Filter { All, Only, Except }

	public enum Rotations { Silent, None }

	private final NumberSetting radius = number("Radius", "Reach from your eyes, blocks", 4.0, 1.0, 6.0, 0.1);
	private final EnumSetting<Filter> filter = choice("Filter", "All blocks, Only the listed ones, or all Except them", Filter.All);
	private final StringSetting blocks = when(() -> !filter.is(Filter.All),
		text("Blocks", "Comma-separated block ids, e.g. stone,dirt,oak_log", "stone,dirt,grass_block"));
	private final BoolSetting flatten = bool("Flatten", "Only break blocks at or above your feet", true);
	private final NumberSetting perTick = number("PerTick", "Creative: blocks broken per tick", 4, 1, 40, 1);
	private final EnumSetting<Rotations> rotations = choice("Rotations", "Silent: server sees you look at each block. None: don't aim", Rotations.Silent);
	private final BoolSetting swing = bool("Swing", "Play the swing animation (client-side only)", true);

	private BlockPos current;
	private List<String> ids = List.of();

	public Nuker() {
		super("Nuker", "Breaks all blocks around you", Category.World, Style.Blatant);
		blocks.onChange(v -> ids = parse(v));
		ids = parse(blocks.get());
		on(TickEvent.Pre.class, e -> tick(mc.player), Priority.HIGH);
		on(RenderWorldEvent.class, e -> {
			if (current != null) {
				Gizmos.cuboid(current, GizmoStyle.stroke(Theme.BLATANT, 1.5f));
			}
		});
	}

	@Override
	protected void onEnable() {
		current = null;
	}

	@Override
	protected void onDisable() {
		if (current != null && mc.gameMode != null) {
			mc.gameMode.stopDestroyBlock();
		}
		current = null;
	}

	private static List<String> parse(String value) {
		return Arrays.stream(value.toLowerCase(Locale.ROOT).split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
	}

	private void tick(LocalPlayer player) {
		Vec3 eye = player.getEyePosition();

		if (player.getAbilities().instabuild) {
			for (int i = 0; i < perTick.getInt(); i++) {
				BlockPos pos = nearest(player, eye);
				if (pos == null) {
					break;
				}
				aim(eye, pos);
				mc.gameMode.startDestroyBlock(pos, BlockUtil.faceToward(pos, eye));
				swing(player);
			}
			current = null;
			return;
		}

		if (current == null || !valid(player, eye, current)) {
			current = nearest(player, eye);
		}
		if (current != null) {
			aim(eye, current);
			mc.gameMode.continueDestroyBlock(current, BlockUtil.faceToward(current, eye));
			swing(player);
		}
	}

	private BlockPos nearest(LocalPlayer player, Vec3 eye) {
		int r = (int) Math.ceil(radius.getDouble());
		BlockPos origin = BlockPos.containing(eye);
		BlockPos best = null;
		double bestDistance = Double.MAX_VALUE;
		for (BlockPos pos : BlockPos.betweenClosed(origin.offset(-r, -r, -r), origin.offset(r, r, r))) {
			if (!valid(player, eye, pos)) {
				continue;
			}
			double distance = Vec3.atCenterOf(pos).distanceToSqr(eye);
			if (distance < bestDistance) {
				bestDistance = distance;
				best = pos.immutable();
			}
		}
		return best;
	}

	private boolean valid(LocalPlayer player, Vec3 eye, BlockPos pos) {
		if (Vec3.atCenterOf(pos).distanceToSqr(eye) > radius.getDouble() * radius.getDouble()) {
			return false;
		}
		if (flatten.isOn() && pos.getY() < Math.floor(player.getY())) {
			return false;
		}
		if (!BlockUtil.canMine(mc.level, pos)) {
			return false;
		}
		if (filter.is(Filter.All)) {
			return true;
		}
		boolean listed = ids.contains(BlockUtil.id(mc.level.getBlockState(pos)));
		return filter.is(Filter.Only) == listed;
	}

	private void aim(Vec3 eye, BlockPos pos) {
		if (rotations.is(Rotations.Silent)) {
			Redline.rotations().request(RotationUtil.toward(eye, Vec3.atCenterOf(pos)), Priority.NORMAL);
		}
	}

	private void swing(LocalPlayer player) {
		if (swing.isOn()) {
			player.swing(InteractionHand.MAIN_HAND, player.getMainHandItem().getAttackAnimation(), false);
		}
	}

	@Override
	public String hudInfo() {
		return radius.display();
	}
}
