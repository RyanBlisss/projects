package dev.redline.module.world;

import dev.redline.Redline;
import dev.redline.event.Priority;
import dev.redline.event.events.EdgeSafetyEvent;
import dev.redline.event.events.PlayerUpdateEvent;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.rotation.Rotation;
import dev.redline.rotation.RotationUtil;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.BlockUtil;
import dev.redline.util.MoveUtil;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Places blocks under you as you walk.
 * <ul>
 *   <li><b>Ghost</b> — assisted legit bridging: auto-sneak at block edges ("eagle") and right-click for
 *   you when your own crosshair is on a face that extends the bridge. Your aim is never touched.</li>
 *   <li><b>Blatant</b> — finds the spot itself, aims (silently) at a neighbor face, places, optionally
 *   towers straight up while jump is held, and keeps you from walking off edges.</li>
 * </ul>
 * Placement reproduces a vanilla right-click: {@code ServerboundUseItemOnPacket}, swing client-side.
 */
public final class Scaffold extends Module {
	public enum Rotations { Silent, None }

	public enum Switch { Silent, Normal, None }

	// Ghost
	private final BoolSetting eagle = ghostOnly(bool("Eagle", "Sneak automatically at block edges", true));
	private final BoolSetting autoPlace = ghostOnly(bool("AutoPlace", "Click when your crosshair is on a face that extends the bridge", true));
	private final NumberSetting minDelay = ghostOnly(number("MinDelay", "Shortest wait between clicks, ticks", 1, 0, 10, 1));
	private final NumberSetting maxDelay = ghostOnly(number("MaxDelay", "Longest wait between clicks, ticks", 3, 0, 10, 1));

	// Blatant
	private final NumberSetting delay = blatantOnly(number("Delay", "Ticks between placements", 0, 0, 10, 1));
	private final NumberSetting expand = blatantOnly(number("Expand", "Place this many blocks ahead in your walking direction", 0, 0, 5, 1));
	private final EnumSetting<Rotations> rotations = blatantOnly(choice("Rotations", "Silent: server sees you aim at the face. None: place without aiming", Rotations.Silent));
	private final NumberSetting turnSpeed = blatantOnly(number("TurnSpeed", "Max degrees per tick per axis (0 = instant)", 0, 0, 180, 1));
	private final BoolSetting tower = blatantOnly(bool("Tower", "Go straight up while holding jump without moving", true));
	private final NumberSetting towerSpeed = blatantOnly(number("TowerSpeed", "Upward speed when towering, blocks/tick (vanilla jump 0.42)", 0.42, 0.10, 1.00, 0.01));
	private final BoolSetting safeWalk = blatantOnly(bool("SafeWalk", "Never walk off edges", true));
	private final BoolSetting keepSprint = blatantOnly(bool("KeepSprint", "Allow sprinting while scaffolding", false));

	// Shared
	private final EnumSetting<Switch> switchMode = choice("Switch",
		"Silent: swap to blocks only for the placement. Normal: select the block slot. None: use the held item", Switch.Silent);
	private final BoolSetting swing = bool("Swing", "Play the swing animation (client-side only)", true);

	private int cooldown;
	private BlockUtil.Placement pending;

	public Scaffold() {
		super("Scaffold", "Places blocks under you", Category.World, Style.Ghost, Style.Blatant);
		on(PlayerUpdateEvent.class, e -> beforePhysics(mc.player));
		on(TickEvent.Pre.class, e -> planBlatant(mc.player));
		// Post: after this tick's movement packet carried the rotation, like a click on the next frame.
		on(TickEvent.Post.class, e -> place(mc.player));
		on(EdgeSafetyEvent.class, e -> {
			if (style() == Style.Blatant && safeWalk.isOn()) {
				e.setSafe(true);
			}
		});
	}

	@Override
	protected void onEnable() {
		cooldown = 0;
		pending = null;
	}

	// ---- ghost --------------------------------------------------------------

	private void beforePhysics(LocalPlayer player) {
		if (style() == Style.Ghost) {
			if (eagle.isOn() && player.onGround() && overEdge(player)) {
				Input keys = player.input.keyPresses;
				player.input.keyPresses = new Input(keys.forward(), keys.backward(), keys.left(), keys.right(), keys.jump(), true, keys.sprint());
			}
			return;
		}

		if (!keepSprint.isOn() && pending != null) {
			player.setSprinting(false);
		}
		// Tower: jump held, no horizontal input, a block to stand on just got placed.
		if (tower.isOn() && player.input.keyPresses.jump() && !MoveUtil.hasMovementInput(player) && player.onGround()) {
			player.setDeltaMovement(0, towerSpeed.getDouble(), 0);
		}
	}

	/** Standing on ground but the block right under the player's center is air. */
	private boolean overEdge(LocalPlayer player) {
		BlockPos under = BlockPos.containing(player.getX(), player.getY() - 0.5, player.getZ());
		return BlockUtil.isReplaceable(mc.level, under);
	}

	// ---- blatant ------------------------------------------------------------

	private void planBlatant(LocalPlayer player) {
		pending = null;
		if (style() != Style.Blatant) {
			return;
		}
		BlockPos target = findTarget(player);
		if (target == null) {
			return;
		}
		pending = BlockUtil.findPlacement(mc.level, target);
		if (pending != null && rotations.is(Rotations.Silent)) {
			Rotation from = Redline.rotations().serverRotation();
			Rotation goal = RotationUtil.toward(player.getEyePosition(), pending.hitVec());
			Redline.rotations().request(RotationUtil.step(from, goal, turnSpeed.getFloat()), Priority.HIGH);
		}
	}

	/** The first free spot below the feet, walking up to {@code Expand} blocks ahead. */
	private BlockPos findTarget(LocalPlayer player) {
		BlockPos feet = BlockPos.containing(player.getX(), player.getY() - 1, player.getZ());
		Vec3 dir = MoveUtil.inputDirection(player);
		for (int i = 0; i <= expand.getInt(); i++) {
			BlockPos pos = BlockPos.containing(player.getX() + dir.x * i, feet.getY(), player.getZ() + dir.z * i);
			if (BlockUtil.isReplaceable(mc.level, pos)) {
				return pos;
			}
		}
		return null;
	}

	// ---- placing ------------------------------------------------------------

	private void place(LocalPlayer player) {
		if (cooldown > 0) {
			cooldown--;
			return;
		}

		BlockHitResult hit;
		if (style() == Style.Ghost) {
			if (!autoPlace.isOn() || !(mc.hitResult instanceof BlockHitResult aimed) || aimed.getType() != HitResult.Type.BLOCK) {
				return;
			}
			// Only clicks that extend the bridge: the new block lands below your feet level.
			BlockPos result = aimed.getBlockPos().relative(aimed.getDirection());
			if (result.getY() >= player.getY() || !BlockUtil.isReplaceable(mc.level, result)) {
				return;
			}
			hit = aimed;
		} else {
			if (pending == null) {
				return;
			}
			if (rotations.is(Rotations.Silent)
				&& !RotationUtil.hits(player.getEyePosition(), Redline.rotations().serverRotation(), new AABB(pending.neighbor()), 6)) {
				return; // still turning toward the face
			}
			hit = pending.hitResult();
		}

		int slot = BlockUtil.findBlockSlot(player);
		if (slot < 0 && !switchMode.is(Switch.None)) {
			return;
		}
		int previous = player.getInventory().getSelectedSlot();
		if (!switchMode.is(Switch.None)) {
			player.getInventory().setSelectedSlot(slot);
		}

		InteractionResult result = mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit);
		if (result instanceof InteractionResult.Success success && success.swingSource() == InteractionResult.SwingSource.PREDICTED && swing.isOn()) {
			player.swing(InteractionHand.MAIN_HAND, player.getMainHandItem().getInteractAnimation(), false);
		}

		if (switchMode.is(Switch.Silent)) {
			player.getInventory().setSelectedSlot(previous);
		}
		cooldown = style() == Style.Ghost ? randomDelay() : delay.getInt();
	}

	private int randomDelay() {
		int lo = Math.min(minDelay.getInt(), maxDelay.getInt());
		int hi = Math.max(minDelay.getInt(), maxDelay.getInt());
		return ThreadLocalRandom.current().nextInt(lo, hi + 1);
	}

	@Override
	public String hudInfo() {
		return style() == Style.Ghost ? "Eagle" : (tower.isOn() ? "Tower" : "Bridge");
	}
}
