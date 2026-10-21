package dev.redline.dev;

import com.mojang.blaze3d.platform.InputConstants;
import dev.redline.Redline;
import dev.redline.config.BuiltInConfigs;
import dev.redline.event.Listener;
import dev.redline.event.Priority;
import dev.redline.event.events.ClientBrandEvent;
import dev.redline.event.events.KeyInputEvent;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.module.client.HudModule;
import dev.redline.module.client.MenuModule;
import dev.redline.module.client.Rotations;
import dev.redline.module.combat.*;
import dev.redline.module.movement.*;
import dev.redline.module.packet.Blink;
import dev.redline.module.packet.ClientBrand;
import dev.redline.module.packet.PacketLogger;
import dev.redline.module.packet.PingSpoof;
import dev.redline.module.packet.Timer;
import dev.redline.module.render.Breadcrumbs;
import dev.redline.module.render.ESP;
import dev.redline.module.render.Fullbright;
import dev.redline.module.render.NameTags;
import dev.redline.module.render.NoHurtCam;
import dev.redline.module.render.Tracers;
import dev.redline.module.render.Trajectories;
import dev.redline.module.world.FastBreak;
import dev.redline.module.world.FastPlace;
import dev.redline.module.world.InvManager;
import dev.redline.module.world.Nuker;
import dev.redline.module.world.Scaffold;
import dev.redline.rotation.Rotation;
import dev.redline.rotation.RotationUtil;
import dev.redline.setting.Setting;
import dev.redline.ui.Notifications;
import dev.redline.ui.click.ClickGuiScreen;
import dev.redline.util.InventoryUtil;
import dev.redline.util.KeyUtil;
import dev.redline.event.Listener;
import dev.redline.event.Priority;
import dev.redline.event.events.AttackEvent;
import dev.redline.event.events.PacketEvent;
import dev.redline.mixin.MinecraftAccessor;
import dev.redline.module.combat.AutoDrain;
import dev.redline.module.combat.AutoMace;
import dev.redline.module.combat.BreachSwap;
import dev.redline.module.combat.WindJump;
import dev.redline.module.combat.PearlCatcher;
import dev.redline.module.combat.Backtrack;
import dev.redline.module.combat.LookHit;
import dev.redline.module.combat.PearlFollow;
import dev.redline.module.combat.WindChargeAura;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import dev.redline.util.Trajectory;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Dev-only automated in-game module tests: {@code ./gradlew runClient -PdevTest} (world "Redline Test").
 * <p>
 * Builds a platform far from spawn, then for each module (and each style of dual modules) sets up a
 * scenario with server commands, holds real keys, runs the module, and checks the outcome where a
 * check is defined. Listener exceptions and disconnects (with the server's reason) are recorded; after
 * a disconnect it rejoins and continues. The config is never written. Report: {@code run/redline-test-report.txt}.
 */
public final class ModuleTest {
	private static final String WORLD = "Redline Test";
	private static final int X = 10000, Y = 200, Z = 10000; // platform top block layer is Y; player stands at Y+1

	/** One scenario. {@code check} returns null on success or a failure message; null check = smoke test. */
	private record Test(String name, Class<? extends Module> module, Style style, int ticks,
	                    Consumer<Ctx> setup, Consumer<Ctx> perTick, Function<Ctx, String> check) {
	}

	/** Per-test scratch state. */
	private static final class Ctx {
		Vec3 start;
		float startHealth;
		int tick;
		final Map<String, Object> data = new HashMap<>();
		final List<KeyMapping> held = new ArrayList<>();
		final List<Module> companions = new ArrayList<>();
		final List<Listener<?>> listeners = new ArrayList<>();
	}

	private enum Stage { WaitWorld, WorldSetup, Reset, Setup, Run, Done }

	private static final List<Test> tests = new ArrayList<>();
	private static final List<String> report = new ArrayList<>();
	private static final List<String> errors = new ArrayList<>();
	private static Stage phase = Stage.WaitWorld;
	private static int index;
	private static int wait;
	private static Ctx ctx;
	private static boolean rejoinRequested;
	private static double baselineSpeed = 0.215; // overwritten by the baseline walk
	// Vanilla counts from the baseline runs (fallbacks: the theoretical vanilla values).
	private static int vanillaBreaks = 6;
	private static int vanillaThrows = 10;
	private static long runStartNanos;

	private ModuleTest() {
	}

	public static void installIfRequested() {
		if (!Boolean.getBoolean("redline.devTest")) {
			return;
		}
		Redline.config().setReadOnly(true);
		defineTests();
		String only = System.getProperty("redline.devTestOnly", "");
		if (!only.isBlank()) {
			List<String> wanted = List.of(only.toLowerCase(java.util.Locale.ROOT).split(","));
			tests.removeIf(t -> wanted.stream().noneMatch(w -> t.name().toLowerCase(java.util.Locale.ROOT).contains(w.trim())));
		}
		Redline.EVENTS.observeErrors((listener, error) -> {
			synchronized (errors) {
				errors.add(listener.ownerName() + ": " + error);
			}
		});
		Redline.EVENTS.subscribe(new Listener<>(TickEvent.Any.class, e -> tick(), Priority.LOWEST, "ModuleTest"));
		Redline.LOGGER.info("[DevTest] armed with {} tests", tests.size());
	}

	// ---- scenario helpers ----------------------------------------------------

	private static Minecraft mc() {
		return Minecraft.getInstance();
	}

	private static void cmd(String command) {
		IntegratedServer server = mc().getSingleplayerServer();
		if (server != null) {
			server.execute(() -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), command));
		}
	}

	/** Set until the server has executed every command queued before it (it can lag far behind, e.g. while generating terrain). */
	private static volatile boolean awaitingServer;

	private static void barrier() {
		IntegratedServer server = mc().getSingleplayerServer();
		if (server != null) {
			awaitingServer = true;
			server.execute(() -> awaitingServer = false);
		}
	}

	private static void give(String item) {
		cmd("give @p " + item);
	}

	/** Held from the first tick of the run (not during setup). */
	private static void hold(Ctx c, KeyMapping key) {
		c.held.add(key);
	}

	private static Module module(Class<? extends Module> type) {
		return Redline.modules().get(type);
	}

	private static void set(Module module, String setting, String value) {
		Setting<?> s = setting.equalsIgnoreCase("bind") ? module.bind() : module.getSetting(setting);
		if (s == null) {
			throw new IllegalArgumentException(module.name() + " has no setting " + setting);
		}
		s.parse(value);
	}

	/** Subscribes {@code handler} for this test only (removed when the test ends). */
	private static <E> void listen(Ctx c, Class<E> type, Consumer<E> handler) {
		Listener<E> listener = new Listener<>(type, handler, Priority.NORMAL, "ModuleTest");
		Redline.EVENTS.subscribe(listener);
		c.listeners.add(listener);
	}

	@SuppressWarnings("unchecked")
	private static List<Integer> attackTicks(Ctx c) {
		return (List<Integer>) c.data.computeIfAbsent("attackTicks", k -> new ArrayList<Integer>());
	}

	@SuppressWarnings("unchecked")
	private static List<String> packetLog(Ctx c) {
		return (List<String>) c.data.computeIfAbsent("packetLog", k -> new ArrayList<String>());
	}

	private static void companion(Ctx c, Class<? extends Module> type, String... settings) {
		Module m = module(type);
		for (int i = 0; i + 1 < settings.length; i += 2) {
			set(m, settings[i], settings[i + 1]);
		}
		m.setEnabled(true);
		c.companions.add(m);
	}

	private static double horizontal(Vec3 a, Vec3 b) {
		return Math.hypot(a.x - b.x, a.z - b.z);
	}

	private static void vulnerable() {
		cmd("effect clear @p minecraft:resistance");
	}

	private static Zombie zombie() {
		List<Zombie> found = mc().level.getEntitiesOfClass(Zombie.class, new AABB(X - 20, Y - 5, Z - 20, X + 20, Y + 20, Z + 20));
		return found.isEmpty() ? null : found.getFirst();
	}

	private static String zombieHurt(Ctx c) {
		Zombie z = zombie();
		return z == null || !z.isAlive() || z.getHealth() < z.getMaxHealth() ? null : "zombie not damaged (health " + z.getHealth() + ")";
	}

	private static int count(Item item) {
		return InventoryUtil.count(s -> s.is(item)) + (mc().player.getOffhandItem().is(item) ? mc().player.getOffhandItem().getCount() : 0);
	}

	private static String countDropped(Ctx c, Item item) {
		int before = (int) c.data.get("count");
		int now = count(item);
		return now < before ? null : item + " count unchanged (" + before + ")";
	}

	/** Records the position at tick 10 (after acceleration), for {@link #speedSince10}. */
	private static void markAt10(Ctx c) {
		if (c.tick == 10) {
			c.data.put("from", mc().player.position());
		}
	}

	/** Horizontal blocks/tick since tick 10, as a fraction of the baseline walk. */
	private static double speedSince10(Ctx c, int ticks) {
		return horizontal((Vec3) c.data.get("from"), mc().player.position()) / (ticks - 10) / baselineSpeed;
	}

	/** Null if the camera is still where the reset put it (yaw -90, pitch 0): modules must aim silently. */
	private static String cameraUntouched() {
		LocalPlayer p = mc().player;
		return Math.abs(Mth.wrapDegrees(p.getYRot() + 90)) < 1 && Math.abs(p.getXRot()) < 1 ? null
			: String.format("camera moved (yaw %.1f, pitch %.1f)", p.getYRot(), p.getXRot());
	}

	private static void trackHighestY(Ctx c) {
		double y = mc().player.getY();
		c.data.merge("highest", y, (a, b) -> Math.max((double) a, (double) b));
	}

	private static double rise(Ctx c) {
		return (double) c.data.getOrDefault("highest", c.start.y) - c.start.y;
	}

	private static void trackLowestY(Ctx c) {
		double y = mc().player.getY();
		c.data.merge("lowest", y, (a, b) -> Math.min((double) a, (double) b));
	}

	private static void summonZombie(double dx, boolean noAi) {
		cmd("summon husk " + (X + dx + 0.5) + " " + (Y + 1) + " " + (Z + 0.5) + (noAi ? " {NoAI:1b,PersistenceRequired:1b}" : " {PersistenceRequired:1b}"));
	}

	// ---- test definitions -------------------------------------------------------

	private static void add(String name, Class<? extends Module> module, Style style, int ticks,
	                        Consumer<Ctx> setup, Consumer<Ctx> perTick, Function<Ctx, String> check) {
		tests.add(new Test(name, module, style, ticks, setup == null ? c -> { } : setup, perTick == null ? c -> { } : perTick, check));
	}

	private static void smoke(Class<? extends Module> module, Style style, Consumer<Ctx> setup) {
		add(module.getSimpleName() + (style != null ? " " + style : ""), module, style, 60, setup, null, null);
	}

	private static void defineTests() {
		Consumer<Ctx> forward = c -> hold(c, mc().options.keyUp);
		Consumer<Ctx> zombieAhead = c -> summonZombie(2, true);

		add("Baseline walk", null, null, 40, forward, c -> {
			if (c.tick == 10) {
				c.data.put("from", mc().player.position());
			}
		}, c -> {
			Vec3 from = (Vec3) c.data.get("from");
			baselineSpeed = horizontal(from, mc().player.position()) / 30.0;
			return null;
		});

		// Movement
		add("Fly Motion", Fly.class, null, 40, c -> { set(module(Fly.class), "Mode", "Motion"); hold(c, mc().options.keyJump); }, null,
			c -> mc().player.getY() - c.start.y > 3 ? null : "rose only " + String.format("%.2f", mc().player.getY() - c.start.y));
		add("Fly Vanilla", Fly.class, null, 40, c -> { set(module(Fly.class), "Mode", "Vanilla"); hold(c, mc().options.keyJump); }, null,
			c -> mc().player.getY() - c.start.y > 1 ? null : "rose only " + String.format("%.2f", mc().player.getY() - c.start.y));
		add("Speed Blatant", Speed.class, Style.Blatant, 40, c -> { set(module(Speed.class), "Multiplier", "1.50"); forward.accept(c); }, c -> {
			if (c.tick == 10) {
				c.data.put("from", mc().player.position());
			}
		}, c -> {
			double v = horizontal((Vec3) c.data.get("from"), mc().player.position()) / 30.0;
			return v > baselineSpeed * 1.3 ? null : String.format("speed %.3f vs baseline %.3f", v, baselineSpeed);
		});
		add("Speed Ghost", Speed.class, Style.Ghost, 40, c -> { forward.accept(c); hold(c, mc().options.keySprint); }, c -> {
			if (!mc().player.onGround()) {
				c.data.put("air", true);
			}
		}, c -> c.data.containsKey("air") ? null : "never sprint-jumped");
		add("Step", Step.class, null, 40, c -> { cmd("fill " + (X + 2) + " " + (Y + 1) + " " + (Z - 1) + " " + (X + 20) + " " + (Y + 1) + " " + (Z + 1) + " stone"); forward.accept(c); },
			null, c -> mc().player.getY() >= c.start.y + 0.9 ? null : "didn't step up (dy " + String.format("%.2f", mc().player.getY() - c.start.y) + ")");
		for (String mode : List.of("Spoof", "Packet")) {
			add("NoFall " + mode, NoFall.class, null, 70, c -> { set(module(NoFall.class), "Mode", mode); vulnerable(); cmd("tp @p " + (X + 0.5) + " " + (Y + 25) + " " + (Z + 0.5)); },
				null, c -> mc().player.getHealth() >= c.startHealth - 0.01 ? null : "took fall damage (" + c.startHealth + " → " + mc().player.getHealth() + ")");
		}
		for (String mode : List.of("Solid", "Bounce")) {
			add("Jesus " + mode, Jesus.class, null, 50, c -> {
				set(module(Jesus.class), "Mode", mode);
				cmd("fill " + (X + 1) + " " + Y + " " + (Z - 3) + " " + (X + 8) + " " + Y + " " + (Z + 3) + " water");
				forward.accept(c);
			}, null, c -> !mc().player.isUnderWater() ? null : "sank under water");
		}
		add("Sprint", Sprint.class, null, 30, forward, null, c -> mc().player.isSprinting() ? null : "not sprinting");
		add("Glide", Glide.class, null, 40, c -> cmd("tp @p " + (X + 0.5) + " " + (Y + 20) + " " + (Z + 0.5)), null,
			c -> c.start.y - mc().player.getY() < 4 ? null : "fell " + String.format("%.1f", c.start.y - mc().player.getY()) + " blocks");
		// NoSlow: eating (golden apples can always be eaten) slows vanilla walking to 0.20; cobwebs to ~0.05.
		Consumer<Ctx> eatWhileWalking = c -> { give("golden_apple 16"); forward.accept(c); hold(c, mc().options.keyUse); };
		add("NoSlow Item", NoSlow.class, null, 40, c -> { set(module(NoSlow.class), "ItemSpeed", "1.00"); eatWhileWalking.accept(c); },
			ModuleTest::markAt10, c -> speedSince10(c, 40) > 0.80 ? null : String.format("eating speed %.2f of walking", speedSince10(c, 40)));
		add("NoSlow Webs", NoSlow.class, null, 40, c -> {
			cmd("fill " + (X + 1) + " " + (Y + 1) + " " + (Z - 1) + " " + (X + 14) + " " + (Y + 2) + " " + (Z + 1) + " cobweb");
			forward.accept(c);
		}, ModuleTest::markAt10, c -> speedSince10(c, 40) > 0.80 ? null : String.format("speed in cobwebs %.2f of walking", speedSince10(c, 40)));
		add("Phase Clip", Phase.class, null, 40, c -> { cmd("fill " + (X + 2) + " " + (Y + 1) + " " + (Z - 1) + " " + (X + 2) + " " + (Y + 2) + " " + (Z + 1) + " stone"); forward.accept(c); }, null, null);
		add("Phase NoClip", Phase.class, null, 40, c -> { set(module(Phase.class), "Mode", "NoClip"); forward.accept(c); }, null, null);
		add("AntiAFK", AntiAFK.class, null, 140, c -> set(module(AntiAFK.class), "Interval", "5"), null, null);
		// A 2-wide, 3-deep trench straight ahead, the far side continuing.
		Consumer<Ctx> trench = c -> cmd("fill " + (X + 3) + " " + (Y - 2) + " " + (Z - 1) + " " + (X + 4) + " " + Y + " " + (Z + 1) + " air");
		add("SafeWalk", SafeWalk.class, null, 50, c -> { trench.accept(c); forward.accept(c); }, ModuleTest::trackLowestY,
			c -> (double) c.data.get("lowest") >= Y + 0.9 ? null : String.format("walked off the edge (lowest y %.1f)", (double) c.data.get("lowest")));
		add("Sneak", Sneak.class, null, 20, null, null, c -> mc().player.isCrouching() ? null : "not crouching");
		add("AutoWalk", AutoWalk.class, null, 40, null, null,
			c -> horizontal(c.start, mc().player.position()) > 3 ? null : String.format("moved only %.1f blocks", horizontal(c.start, mc().player.position())));
		add("Parkour", Parkour.class, null, 60, c -> { trench.accept(c); forward.accept(c); hold(c, mc().options.keySprint); }, ModuleTest::trackLowestY, c -> {
			double lowest = (double) c.data.get("lowest");
			return lowest < Y + 0.5 ? String.format("fell into the trench (lowest y %.1f)", lowest)
				: mc().player.getX() < X + 6 ? String.format("didn't cross (x %.1f)", mc().player.getX() - X) : null;
		});
		add("Spider", Spider.class, null, 40, c -> {
			cmd("fill " + (X + 2) + " " + (Y + 1) + " " + (Z - 1) + " " + (X + 2) + " " + (Y + 8) + " " + (Z + 1) + " stone");
			forward.accept(c);
		}, ModuleTest::trackHighestY, c -> rise(c) >= 4 ? null : String.format("climbed only %.1f", rise(c)));
		add("FastLadder", FastLadder.class, null, 40, c -> {
			cmd("fill " + (X + 2) + " " + (Y + 1) + " " + Z + " " + (X + 2) + " " + (Y + 10) + " " + Z + " stone");
			cmd("fill " + (X + 1) + " " + (Y + 1) + " " + Z + " " + (X + 1) + " " + (Y + 10) + " " + Z + " ladder[facing=west]");
			forward.accept(c);
		}, ModuleTest::trackHighestY, c -> rise(c) >= 8.5 ? null : String.format("climbed %.1f in 2 s (vanilla ~6)", rise(c)));
		add("HighJump", HighJump.class, null, 40, c -> hold(c, mc().options.keyJump), ModuleTest::trackHighestY,
			c -> rise(c) >= 2.5 ? null : String.format("jumped only %.2f high", rise(c)));
		add("LongJump", LongJump.class, null, 40, c -> { forward.accept(c); hold(c, mc().options.keySprint); },
			c -> mc().options.keyJump.setDown(c.tick >= 6 && c.tick < 8),
			c -> horizontal(c.start, mc().player.position()) > 9 ? null
				: String.format("went %.1f blocks (walking + sprint-jump ~7)", horizontal(c.start, mc().player.position())));
		smoke(Strafe.class, null, c -> { forward.accept(c); hold(c, mc().options.keyJump); });
		add("Strafe AroundTarget", Strafe.class, null, 60, c -> {
			set(module(Strafe.class), "AroundTarget", "true");
			set(module(Strafe.class), "RequireSpeed", "false");
			set(module(Strafe.class), "Hostiles", "true");
			set(module(Strafe.class), "Radius", "3.0");
			summonZombie(4, true);
			forward.accept(c);
		}, c -> {
			Zombie z = zombie();
			if (z == null || c.tick < 15) {
				return; // let it reach the circle first
			}
			double angle = Math.atan2(mc().player.getZ() - z.getZ(), mc().player.getX() - z.getX());
			if (c.data.containsKey("angle")) {
				double step = Mth.wrapDegrees(Math.toDegrees(angle - (double) c.data.get("angle")));
				c.data.merge("swept", Math.abs(step), (a, b) -> (double) a + (double) b);
			}
			c.data.put("angle", angle);
		}, c -> {
			Zombie z = zombie();
			if (z == null) {
				return "target gone";
			}
			double distance = horizontal(z.position(), mc().player.position());
			double swept = (double) c.data.getOrDefault("swept", 0.0);
			return Math.abs(distance - 3.0) > 0.8 ? String.format("%.1f blocks from the target (wanted 3.0)", distance)
				: swept < 90 ? String.format("circled only %.0f°", swept) : null;
		});
		add("AntiLevitation", AntiLevitation.class, null, 50, c -> cmd("effect give @p levitation 5 2 true"), ModuleTest::trackHighestY,
			c -> rise(c) < 1 ? null : String.format("levitated %.1f blocks", rise(c)));
		// InvMove reads the physical keyboard, which the harness can't press: just check it runs.
		smoke(InvMove.class, Style.Ghost, c -> { });
		smoke(InvMove.class, Style.Blatant, c -> { });

		// Combat — hitting a zombie
		for (Style style : Style.values()) {
			add("KillAura " + style, KillAura.class, style, 80, zombieAhead, null, ModuleTest::zombieHurt);
			add("MultiAura " + style, MultiAura.class, style, 80, zombieAhead, null, ModuleTest::zombieHurt);
		}
		add("TriggerBot", TriggerBot.class, null, 60, zombieAhead, null, ModuleTest::zombieHurt);
		add("TriggerBot Mace", TriggerBot.class, null, 40, c -> {
			set(module(TriggerBot.class), "Mace", "true");
			give("mace");
			summonZombie(0, true); // right below where you'll fall from
		}, c -> {
			if (c.tick == 1) {
				cmd("tp @p " + (X + 0.5) + " " + (Y + 7) + " " + (Z + 0.5) + " -90 90"); // looking straight down
			}
		}, ModuleTest::zombieHurt);
		add("AutoClicker", AutoClicker.class, null, 60, c -> { zombieAhead.accept(c); hold(c, mc().options.keyAttack); }, null, ModuleTest::zombieHurt);
		// AimBot: a husk ~27° off to the side must end up under the crosshair.
		Consumer<Ctx> huskOffAxis = c -> {
			cmd("summon husk " + (X + 3.5) + " " + (Y + 1) + " " + (Z + 2.0) + " {NoAI:1b,PersistenceRequired:1b}");
			hold(c, mc().options.keyAttack);
		};
		add("AimBot", AimBot.class, null, 40, huskOffAxis, null, c -> {
			Zombie z = zombie();
			if (z == null) {
				return "no target";
			}
			LocalPlayer p = mc().player;
			Rotation view = new Rotation(p.getYRot(), p.getXRot());
			// AimBot aims at the nearest point of the hitbox: what counts is that the crosshair is on it.
			return RotationUtil.hits(p.getEyePosition(), view, z.getBoundingBox(), 8) ? null
				: String.format("crosshair not on the target (%.1f° from its center)", RotationUtil.angle(view,
					RotationUtil.toward(p.getEyePosition(), z.getBoundingBox().getCenter())));
		});
		// Predictions: the husk crosses in front of you (+Z, across your line of sight) at 0.1 b/tick; the aim
		// must be on where it will be in 8 ticks (0.8 blocks ahead), not on where it is.
		add("AimBot Predictions", AimBot.class, null, 30, c -> {
			set(module(AimBot.class), "Predictions", "true");
			set(module(AimBot.class), "PredictTicks", "8.0");
			set(module(AimBot.class), "Range", "8.0");
			set(module(AimBot.class), "MinSpeed", "6.0");
			set(module(AimBot.class), "MaxSpeed", "6.0");
			cmd("summon husk " + (X + 4.5) + " " + (Y + 1) + " " + (Z - 1.0) + " {NoAI:1b,PersistenceRequired:1b}");
			hold(c, mc().options.keyAttack);
		}, c -> {
			// Relative to each husk, not the command source (the server, at spawn).
			cmd("execute as @e[type=husk,x=" + X + ",y=" + Y + ",z=" + Z + ",distance=..20] at @s run tp @s ~ ~ ~0.1");
		}, c -> {
			Zombie z = zombie();
			if (z == null) {
				return "no target";
			}
			LocalPlayer p = mc().player;
			// The crosshair's yaw must be clearly ahead of the target's center toward where it'll be in
			// PredictTicks (8) ticks — a leading aim. A plain aim trails behind the center (measured: -66%;
			// with predictions and AimAt Best, which sits on the near edge of the predicted hitbox: ~+40%).
			Vec3 eye = p.getEyePosition();
			Vec3 center = z.getBoundingBox().getCenter();
			float yawNow = RotationUtil.toward(eye, center).yaw();
			float yawAhead = RotationUtil.toward(eye, center.add(0, 0, 0.1 * 8)).yaw();
			float span = Mth.wrapDegrees(yawAhead - yawNow);
			float aimed = Mth.wrapDegrees(p.getYRot() - yawNow);
			float share = aimed / span;
			return share > 0.2 ? null : String.format("aim not leading the target (%.0f%% of the way to where it'll be)", share * 100);
		});
		add("TPAura", TPAura.class, null, 60, c -> summonZombie(10, true), null, ModuleTest::zombieHurt);
		add("BowAimbot", BowAimbot.class, null, 60, c -> { give("bow"); give("arrow 16"); zombieAhead.accept(c); hold(c, mc().options.keyUse); }, null, null);
		add("Reach", Reach.class, null, 40, zombieAhead, null, null);
		for (Style style : Style.values()) {
			add("Velocity " + style, Velocity.class, style, 100, c -> summonZombie(2, false), null, null);
		}
		add("Criticals + KillAura", Criticals.class, null, 100, c -> {
			companion(c, KillAura.class, "Style", "Blatant");
			zombieAhead.accept(c);
		}, null, ModuleTest::zombieHurt);

		// Combat — mace
		add("MaceSmash + KillAura", MaceSmash.class, null, 60, c -> {
			give("mace");
			companion(c, KillAura.class, "Style", "Blatant");
			zombieAhead.accept(c);
		}, null, c -> {
			Zombie z = zombie();
			return z == null || !z.isAlive() || z.getHealth() <= z.getMaxHealth() - 12 ? null : "smash too weak (health " + (z == null ? 0 : z.getHealth()) + ")";
		});
		smoke(AutoMace.class, null, c -> { give("diamond_sword"); give("mace"); zombieAhead.accept(c); });
		// Mobs never block with shields, so the stun paths can only be checked for running cleanly.
		smoke(AutoStun.class, Style.Ghost, c -> { give("diamond_axe"); zombieAhead.accept(c); });
		smoke(AutoStun.class, Style.Blatant, c -> { give("diamond_axe"); zombieAhead.accept(c); });
		// AutoLunge: a click at the sky with a sword in hand lunges via the spear (attribute swap).
		Consumer<Ctx> lungeKit = c -> {
			give("diamond_sword");
			give("iron_spear[enchantments={lunge:3}]");
			cmd("tp @p " + (X + 0.5) + " " + (Y + 1) + " " + (Z + 0.5) + " -90 -20"); // looking a bit up: no block under the crosshair
		};
		for (Style style : Style.values()) {
			add("AutoLunge " + style, AutoLunge.class, style, 40, lungeKit,
				c -> {
					mc().options.keyAttack.setDown(c.tick >= 5 && c.tick < 7);
					if (mc().player.getMainHandItem().is(Items.IRON_SPEAR)) {
						c.data.merge("spearTicks", 1, (a, b) -> (int) a + (int) b); // visibly in hand
					}
				},
				c -> {
					double moved = horizontal(c.start, mc().player.position());
					int shown = (int) c.data.getOrDefault("spearTicks", 0);
					return moved <= 1.5 ? String.format("didn't lunge (moved %.1f)", moved)
						: !mc().player.getMainHandItem().is(Items.DIAMOND_SWORD) ? "sword not back in hand"
						: shown < 1 ? "the spear never showed in your hand" : shown > 3 ? "the spear stayed out " + shown + " ticks" : null;
				});
		}
		add("AutoLunge attribute", AutoLunge.class, Style.Ghost, 40, c -> {
			set(module(AutoLunge.class), "Swap", "Attribute");
			lungeKit.accept(c);
		}, c -> {
			mc().options.keyAttack.setDown(c.tick >= 5 && c.tick < 7);
			if (mc().player.getMainHandItem().is(Items.IRON_SPEAR)) {
				c.data.put("spearShown", true);
			}
		}, c -> horizontal(c.start, mc().player.position()) <= 1.5 ? "didn't lunge"
			: c.data.containsKey("spearShown") ? "the spear showed in your hand in Attribute mode" : null);
		for (Style style : Style.values()) {
			add("AutoWeb " + style, AutoWeb.class, style, 60, c -> {
				set(module(AutoWeb.class), "Hostiles", "true");
				give("cobweb 8");
				summonZombie(3, true);
			}, null, c -> {
				Zombie z = zombie();
				return z != null && mc().level.getBlockState(z.blockPosition()).is(Blocks.COBWEB) ? null : "no cobweb on the target";
			});
		}
		add("WindJump", WindJump.class, null, 40, c -> {
			give("mace");
			give("wind_charge 8");
			c.data.put("count", 8);
			hold(c, mc().options.keyJump);
		}, null, c -> countDropped(c, Items.WIND_CHARGE));

		// Combat — explosives and blocks (hostiles on so the zombie is a target)
		add("CrystalAura Blatant", CrystalAura.class, Style.Blatant, 80, c -> {
			set(module(CrystalAura.class), "Hostiles", "true");
			give("end_crystal 16");
			c.data.put("count", 16);
			cmd("setblock " + (X + 2) + " " + Y + " " + (Z + 1) + " obsidian");
			summonZombie(2, true);
		}, null, c -> zombieHurt(c) == null || countDropped(c, Items.END_CRYSTAL) == null ? null : "no crystal placed, zombie unhurt");
		add("CrystalAura Ghost", CrystalAura.class, Style.Ghost, 60, c -> {
			give("end_crystal 16");
			c.data.put("count", 16);
			cmd("setblock " + (X + 2) + " " + Y + " " + Z + " obsidian");
			// The macro only acts on what's under the crosshair: look at the obsidian's top face.
			cmd("tp @p " + (X + 0.5) + " " + (Y + 1) + " " + (Z + 0.5) + " -90 39");
		}, null, c -> 16 - count(Items.END_CRYSTAL) >= 2 ? null : "placed " + (16 - count(Items.END_CRYSTAL)) + " crystals (needs place → break → place)");
		add("AnchorAura Blatant", AnchorAura.class, Style.Blatant, 80, c -> {
			set(module(AnchorAura.class), "Hostiles", "true");
			give("respawn_anchor 4");
			give("glowstone 16");
			c.data.put("count", 4);
			summonZombie(3, true);
		}, null, ModuleTest::zombieHurt); // Placing alone isn't enough: it has to go off.
		add("BedAura Blatant", BedAura.class, Style.Blatant, 80, c -> {
			set(module(BedAura.class), "Hostiles", "true");
			// Beds only explode where you can't sleep (Nether, End): same platform, in the Nether.
			String nether = "execute in minecraft:the_nether run ";
			cmd(nether + "forceload add " + (X - 16) + " " + (Z - 16) + " " + (X + 16) + " " + (Z + 16));
			cmd(nether + "kill @e[type=!player,x=" + X + ",y=" + Y + ",z=" + Z + ",distance=..30]");
			cmd(nether + "fill " + (X - 8) + " " + Y + " " + (Z - 8) + " " + (X + 8) + " " + Y + " " + (Z + 8) + " stone");
			cmd(nether + "fill " + (X - 8) + " " + (Y + 1) + " " + (Z - 8) + " " + (X + 8) + " " + (Y + 6) + " " + (Z + 8) + " air");
			cmd(nether + "summon husk " + (X + 3.5) + " " + (Y + 1) + " " + (Z + 0.5) + " {NoAI:1b,PersistenceRequired:1b}");
			cmd(nether + "tp @p " + (X + 0.5) + " " + (Y + 1) + " " + (Z + 0.5) + " -90 0");
			give("red_bed 4");
		}, null, ModuleTest::zombieHurt);
		add("TNTAura Blatant", TNTAura.class, Style.Blatant, 60, c -> {
			set(module(TNTAura.class), "Hostiles", "true");
			give("tnt 8");
			give("flint_and_steel");
			c.data.put("count", 8);
			summonZombie(3, true);
		}, null, c -> countDropped(c, Items.TNT));
		for (Style style : Style.values()) {
			add("Surround " + style, Surround.class, style, 60, c -> give("obsidian 32"), null, c -> {
				BlockPos feet = mc().player.blockPosition();
				int placed = 0;
				for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL) {
					if (mc().level.getBlockState(feet.relative(side)).is(Blocks.OBSIDIAN)) {
						placed++;
					}
				}
				return placed == 4 ? null : placed + "/4 sides placed";
			});
		}
		add("AutoTrap Blatant", AutoTrap.class, Style.Blatant, 60, c -> {
			set(module(AutoTrap.class), "Hostiles", "true");
			give("obsidian 32");
			c.data.put("count", 32);
			summonZombie(3, true);
		}, null, c -> countDropped(c, Items.OBSIDIAN));
		smoke(HoleFill.class, Style.Blatant, c -> give("obsidian 32"));

		// Combat — survival
		for (Style style : Style.values()) {
			add("AutoTotem " + style, AutoTotem.class, style, 40, c -> give("totem_of_undying 2"), null,
				c -> mc().player.getOffhandItem().is(Items.TOTEM_OF_UNDYING) ? null : "no totem in offhand");
			add("AutoTotem " + style + " Inventory", AutoTotem.class, style, 80, c -> {
				give("stone 576"); // fills the hotbar, so the totems land in the main inventory
				give("totem_of_undying 2");
			}, null,
				c -> !mc().player.getOffhandItem().is(Items.TOTEM_OF_UNDYING)
					? "no totem in offhand (" + count(Items.TOTEM_OF_UNDYING) + " in inventory at slot "
						+ InventoryUtil.findAnywhere(st -> st.is(Items.TOTEM_OF_UNDYING)) + ", screen "
						+ (mc().gui.screen() == null ? "none" : mc().gui.screen().getClass().getSimpleName()) + ")"
					: mc().gui.screen() != null ? "inventory left open (" + mc().gui.screen().getClass().getSimpleName() + ")" : null);
			add("AutoPot " + style, AutoPot.class, style, 60, c -> {
				vulnerable();
				give("splash_potion[potion_contents={potion:\"minecraft:healing\"}] 3");
				c.data.put("count", 3);
			}, c -> {
				if (c.tick == 1) {
					cmd("damage @p 12 minecraft:generic"); // items are in the hotbar by now
				}
				c.data.merge("serverPitch", Redline.rotations().serverRotation().pitch(), (a, b) -> Math.max((float) a, (float) b));
			}, c -> {
				String thrown = countDropped(c, Items.SPLASH_POTION);
				if (thrown != null) {
					return thrown;
				}
				// The server (and the model) looked down, the camera didn't.
				float serverPitch = (float) c.data.get("serverPitch");
				return serverPitch < 80 ? "server never saw the player look down (max pitch " + serverPitch + ")" : cameraUntouched();
			});
			add("AutoSoup " + style, AutoSoup.class, style, 140, c -> {
				vulnerable();
				// Vanilla won't eat on a full hunger bar: set it directly, server-side. The reset's Saturation
				// effect is still running and would refill it at once, so remove that first.
				IntegratedServer server = mc().getSingleplayerServer();
				server.execute(() -> server.getPlayerList().getPlayers().forEach(p -> {
					p.removeEffect(net.minecraft.world.effect.MobEffects.SATURATION);
					p.getFoodData().setFoodLevel(10);
					p.getFoodData().setSaturation(0);
				}));
				give("mushroom_stew 3");
				c.data.put("count", 3);
			}, c -> {
				if (c.tick == 1) {
					cmd("damage @p 12 minecraft:generic");
				}
			}, c -> 3 - count(Items.MUSHROOM_STEW) >= 2 ? null : "ate " + (3 - count(Items.MUSHROOM_STEW)) + "/2 soups"); // 10 food + 6 + 6 = full
		}

		// AntiVoid: a 3-wide shaft down to the void, right in the walking path.
		Consumer<Ctx> voidAhead = c -> {
			cmd("fill " + (X + 3) + " " + (mc().level.getMinY()) + " " + (Z - 1) + " " + (X + 5) + " " + Y + " " + (Z + 1) + " air");
			forward.accept(c);
		};
		add("AntiVoid Ghost", AntiVoid.class, Style.Ghost, 60, voidAhead, ModuleTest::trackLowestY,
			c -> (double) c.data.get("lowest") >= Y + 0.9 ? null : String.format("walked off the edge (lowest y %.1f)", (double) c.data.get("lowest")));
		for (String mode : List.of("Motion", "Rescue")) {
			add("AntiVoid Blatant " + mode, AntiVoid.class, Style.Blatant, 60, c -> { set(module(AntiVoid.class), "Mode", mode); voidAhead.accept(c); },
				ModuleTest::trackLowestY, c -> (double) c.data.get("lowest") > Y - 12 ? null : String.format("fell into the void (lowest y %.1f)", (double) c.data.get("lowest")));
		}
		add("AutoArmor Blatant", AutoArmor.class, Style.Blatant, 40, c -> give("diamond_chestplate"), null,
			c -> !mc().player.getItemBySlot(EquipmentSlot.CHEST).isEmpty() ? null : "chestplate not equipped");
		smoke(AutoArmor.class, Style.Ghost, c -> give("diamond_chestplate"));
		add("ElytraFly", ElytraFly.class, null, 50, c -> {
			set(module(ElytraFly.class), "Mode", "Control");
			set(module(ElytraFly.class), "Speed", "0.50");
			cmd("item replace entity @p armor.chest with elytra");
			forward.accept(c);
		}, c -> {
			LocalPlayer p = mc().player;
			if (c.tick == 1) {
				cmd("tp @p " + (X + 0.5) + " " + (Y + 20) + " " + (Z + 0.5) + " -90 0");
			}
			// Gliding starts on a jump press while falling.
			mc().options.keyJump.setDown(c.tick >= 8 && c.tick < 10);
			if (c.tick == 14) {
				c.data.put("from", p.position());
			}
			if (p.isFallFlying()) {
				c.data.put("flying", true);
			}
		}, c -> {
			if (!c.data.containsKey("flying")) {
				return "never started gliding";
			}
			Vec3 from = (Vec3) c.data.get("from");
			double moved = horizontal(from, mc().player.position());
			double sank = from.y - mc().player.getY();
			return moved > 8 && sank < 3 ? null : String.format("moved %.1f, sank %.1f in 36 ticks", moved, sank);
		});

		// Client
		add("HUD", HudModule.class, null, 40, c -> {
			companion(c, Speed.class);
			companion(c, KillAura.class);
		}, c -> {
			if (c.tick == 5) {
				Notifications.toggled(module(Speed.class));
			}
		}, null);
		add("Menu", MenuModule.class, null, 40, null, c -> {
			if (c.tick == 5 && mc().gui.screen() instanceof ClickGuiScreen gui) {
				gui.expand(module(KillAura.class));
				c.data.put("opened", true);
			}
			if (c.tick == 25 && mc().gui.screen() != null) {
				mc().gui.screen().keyPressed(new KeyEvent(InputConstants.KEY_ESCAPE, 27, 0));
			}
		}, c -> !c.data.containsKey("opened") ? "click GUI didn't open"
			: mc().gui.screen() != null ? "Esc didn't close it" : module(MenuModule.class).isEnabled() ? "module still on after closing" : null);
		add("Rotations", Rotations.class, null, 40, null, c -> {
			LocalPlayer p = mc().player;
			Rotation turned = new Rotation(p.getYRot() + 90, 0);
			if (c.tick <= 5) {
				Redline.rotations().request(turned, Priority.HIGH); // a module asking for 5 ticks
			}
			float off = Math.abs(Mth.wrapDegrees(Redline.rotations().serverRotation().yaw() - p.getYRot()));
			if (c.tick == 8) {
				c.data.put("held", off); // Hold (3 ticks): still turned
			}
			c.data.put("final", off);
		}, c -> {
			float held = (float) c.data.get("held");
			float last = (float) c.data.get("final");
			return held < 80 ? String.format("not held after the requests stopped (%.0f° off the camera)", held)
				: last > 1 ? String.format("didn't turn back to the camera (%.0f° off)", last) : null;
		});

		// Packet
		add("ClientBrand", ClientBrand.class, null, 5, c -> set(module(ClientBrand.class), "Brand", "redline-test"), null, c -> {
			// The brand is only sent when joining; check the swap itself on the event the join posts.
			String sent = Redline.EVENTS.post(new ClientBrandEvent("fabric")).brand();
			return sent.equals("redline-test") ? null : "brand sent as '" + sent + "'";
		});
		smoke(PacketLogger.class, null, forward);
		add("Blink Ghost", Blink.class, Style.Ghost, 60, forward, null, null);
		add("Blink Blatant All", Blink.class, Style.Blatant, 60, forward, null, null);
		add("Blink Blatant Movement", Blink.class, Style.Blatant, 60, c -> { set(module(Blink.class), "Packets", "Movement"); forward.accept(c); }, null, null);
		smoke(PingSpoof.class, Style.Ghost, forward);
		add("PingSpoof Blatant All+Incoming", PingSpoof.class, Style.Blatant, 80, c -> {
			set(module(PingSpoof.class), "Packets", "All");
			set(module(PingSpoof.class), "Incoming", "true");
			set(module(PingSpoof.class), "Delay", "300");
			forward.accept(c);
		}, null, null);
		add("Timer x2", Timer.class, null, 60, c -> set(module(Timer.class), "Speed", "2.00"), null, c -> {
			double seconds = (System.nanoTime() - runStartNanos) / 1e9;
			double tps = 60 / seconds;
			return tps > 30 ? null : String.format("only %.1f ticks/s", tps);
		});

		// World
		// Scaffold: a 20-block gap straight ahead (+X), 5 seconds to cross it.
		Consumer<Ctx> gap = c -> {
			give("cobblestone 64");
			cmd("fill " + (X + 1) + " " + Y + " " + (Z - 1) + " " + (X + 20) + " " + Y + " " + (Z + 1) + " air");
		};
		Function<Ctx, String> bridged = c -> {
			double y = mc().player.getY(), progress = mc().player.getX() - (X + 1);
			return y < Y + 0.5 ? String.format("fell off (y %.1f)", y)
				: progress < 3 ? String.format("only %.1f blocks over the gap", Math.max(0, progress)) : cameraUntouched();
		};
		// Both styles: you walk forward looking ahead; only the server-side head looks down at the faces.
		for (Style style : Style.values()) {
			add("Scaffold " + style, Scaffold.class, style, 100, c -> { gap.accept(c); forward.accept(c); }, null, bridged);
		}

		// FastBreak: mine a dirt block the harness puts back each time; vanilla first, for comparison.
		BlockPos minePos = new BlockPos(X + 2, Y + 2, Z); // at eye level, straight ahead
		Consumer<Ctx> mineDirt = c -> {
			give("diamond_shovel");
			cmd("setblock " + minePos.getX() + " " + minePos.getY() + " " + minePos.getZ() + " dirt");
		};
		Consumer<Ctx> countBreaks = c -> {
			if (Boolean.getBoolean("redline.devTestDebug")) {
				Redline.LOGGER.info("[dbg] t{} block={} hit={} delay={}", c.tick, mc().level.getBlockState(minePos).getBlock(),
					mc().hitResult == null ? null : mc().hitResult.getType(), ((dev.redline.mixin.MultiPlayerGameModeAccessor) (Object) mc().gameMode).redline$getDestroyDelay());
			}
			// Hold-to-mine, done the way vanilla's continueAttack does it: the real key only mines while the
			// window has the mouse captured, which a long unattended run can't guarantee.
			if (mc().hitResult instanceof net.minecraft.world.phys.BlockHitResult hit && !mc().level.getBlockState(hit.getBlockPos()).isAir()) {
				mc().gameMode.continueDestroyBlock(hit.getBlockPos(), hit.getDirection());
			}
			boolean air = mc().level.getBlockState(minePos).isAir();
			int airTicks = air ? (int) c.data.merge("airTicks", 1, (a, b) -> (int) a + (int) b) : 0;
			if (!air) {
				c.data.remove("airTicks");
			}
			if (airTicks == 1) {
				c.data.merge("breaks", 1, (a, b) -> (int) a + (int) b);
			}
			// Refill a moment later: the break travels as a packet, the command doesn't — refilling at once
			// could run before the server even broke the block.
			if (airTicks == 3) {
				cmd("setblock " + minePos.getX() + " " + minePos.getY() + " " + minePos.getZ() + " dirt");
			}
		};
		add("FastBreak vanilla baseline", null, null, 60, mineDirt, countBreaks, c -> {
			vanillaBreaks = (int) c.data.getOrDefault("breaks", 0);
			return vanillaBreaks > 0 ? null : "couldn't mine at all";
		});
		add("FastBreak Ghost", FastBreak.class, Style.Ghost, 60, mineDirt, countBreaks, c -> {
			int breaks = (int) c.data.getOrDefault("breaks", 0);
			return breaks >= vanillaBreaks * 1.3 ? null : breaks + " blocks vs vanilla " + vanillaBreaks;
		});
		add("FastBreak Blatant", FastBreak.class, Style.Blatant, 60, c -> { set(module(FastBreak.class), "Multiplier", "3.00"); mineDirt.accept(c); }, countBreaks, c -> {
			int breaks = (int) c.data.getOrDefault("breaks", 0);
			return breaks >= vanillaBreaks * 1.5 ? null : breaks + " blocks vs vanilla " + vanillaBreaks;
		});

		// FastPlace: the right-click cooldown (vanilla 4 ticks) also paces throwing; snowballs show it.
		Consumer<Ctx> throwSnowballs = c -> {
			give("snowball 64");
			cmd("tp @p " + (X + 0.5) + " " + (Y + 1) + " " + (Z + 0.5) + " -90 -30");
			hold(c, mc().options.keyUse);
		};
		add("FastPlace vanilla baseline", null, null, 40, throwSnowballs, null, c -> {
			vanillaThrows = 64 - count(Items.SNOWBALL);
			return vanillaThrows > 0 ? null : "couldn't throw at all";
		});
		add("FastPlace", FastPlace.class, null, 40, c -> { set(module(FastPlace.class), "Delay", "1"); throwSnowballs.accept(c); }, null, c -> {
			int thrown = 64 - count(Items.SNOWBALL);
			return thrown >= vanillaThrows * 1.5 ? null : thrown + " throws vs vanilla " + vanillaThrows;
		});
		add("Nuker", Nuker.class, null, 100, c -> cmd("fill " + (X + 1) + " " + (Y + 1) + " " + (Z - 2) + " " + (X + 3) + " " + (Y + 2) + " " + (Z + 2) + " dirt"), null, c -> {
			int dirt = 0;
			for (BlockPos pos : BlockPos.betweenClosed(X + 1, Y + 1, Z - 2, X + 3, Y + 2, Z + 2)) {
				if (mc().level.getBlockState(pos).is(Blocks.DIRT)) {
					dirt++;
				}
			}
			return dirt < 30 ? null : "nothing broken";
		});

		// Last: this one is supposed to quit the world.
		// Projectiles and XP.
		// Render
		add("ESP Glow", ESP.class, null, 20, c -> {
			set(module(ESP.class), "Mode", "Glow");
			set(module(ESP.class), "Hostiles", "true");
			summonZombie(3, true);
		}, null, c -> {
			Zombie z = zombie();
			return z != null && mc().shouldEntityAppearGlowing(z) ? null : "husk not glowing";
		});
		smoke(ESP.class, null, c -> { set(module(ESP.class), "Hostiles", "true"); summonZombie(3, true); });
		smoke(Tracers.class, null, c -> { set(module(Tracers.class), "Hostiles", "true"); summonZombie(3, true); });
		smoke(NameTags.class, null, c -> { });
		smoke(Breadcrumbs.class, null, forward);
		smoke(Fullbright.class, null, c -> { });
		add("NoHurtCam", NoHurtCam.class, null, 20, c -> vulnerable(), c -> {
			if (c.tick == 3) {
				cmd("damage @p 1 minecraft:generic");
			}
		}, null);
		add("Trajectories pearl", Trajectories.class, null, 80, c -> {
			give("ender_pearl 4");
			cmd("tp @p " + (X + 0.5) + " " + (Y + 1) + " " + (Z + 0.5) + " -90 5"); // lands ~10 blocks out, on the platform
		}, c -> {
			LocalPlayer p = mc().player;
			if (c.tick == 5) {
				Trajectory.Path path = Trajectory.simulate(Trajectory.launchPoint(p, Trajectory.Spec.PEARL),
					Trajectory.launchVelocity(p, new Rotation(p.getYRot(), p.getXRot()), Trajectory.Spec.PEARL),
					Trajectory.Spec.PEARL, 200, p, Trajectory::hittable);
				c.data.put("predicted", path.end());
				mc().gameMode.useItem(p, InteractionHand.MAIN_HAND);
			}
		}, c -> {
			Vec3 predicted = (Vec3) c.data.get("predicted");
			double miss = horizontal(predicted, mc().player.position());
			return miss < 2.0 ? null : String.format("landed %.1f blocks from the prediction", miss);
		});
		add("PearlMacro", PearlMacro.class, Style.Blatant, 30, c -> {
			give("diamond_sword");
			give("ender_pearl 4");
			set(module(PearlMacro.class), "PearlKey", "key.keyboard.g");
			c.data.put("count", 4);
		}, c -> {
			if (c.tick == 3) {
				Redline.EVENTS.post(new KeyInputEvent(InputConstants.getKey("key.keyboard.g"), InputConstants.PRESS, false));
			}
		}, c -> countDropped(c, Items.ENDER_PEARL) != null ? "no pearl thrown"
			: mc().player.getMainHandItem().is(Items.DIAMOND_SWORD) ? null : "sword not back in hand");
		for (int speed : new int[] {60, 0}) { // AimSpeed: the default turn rate, and 0 = snap at once
			add("PearlCatcher AimSpeed" + speed, PearlCatcher.class, null, 80, c -> {
				set(module(PearlCatcher.class), "AimSpeed", String.valueOf(speed));
				give("ender_pearl 4");
				give("wind_charge 16");
				cmd("tp @p " + (X + 0.5) + " " + (Y + 1) + " " + (Z + 0.5) + " -90 -65");
			}, c -> {
				if (c.tick == 5) {
					mc().gameMode.useItem(mc().player, InteractionHand.MAIN_HAND); // the pearl, straight-ish up
				}
				if (mc().player.getMainHandItem().is(Items.WIND_CHARGE)) {
					c.data.merge("windInHand", 1, (a, b) -> (int) a + (int) b); // ticks it was visibly held
				}
				trackHighestY(c);
			}, c -> rise(c) < 3 ? String.format("not caught: rose only %.1f blocks, %d wind charges thrown", rise(c), 16 - count(Items.WIND_CHARGE))
				: (int) c.data.getOrDefault("windInHand", 0) < 2 ? "wind charge never visibly in hand"
				: mc().player.getMainHandItem().is(Items.ENDER_PEARL) ? null : "pearl slot not reselected");
		}
		// Mending armor at ~60% durability, worn.
		Consumer<Ctx> damagedArmor = c -> {
			cmd("item replace entity @p armor.chest with diamond_chestplate[damage=210,enchantments={mending:1}]");
			give("experience_bottle 64");
		};
		// 210 damage = 105 XP = ~15 bottles at the 7 XP average; the prediction should stay close to that.
		Function<Ctx, String> mended = c -> {
			int damage = mc().player.getItemBySlot(EquipmentSlot.CHEST).getDamageValue();
			int used = 64 - count(Items.EXPERIENCE_BOTTLE);
			return damage > 0 ? "armor not fully repaired (damage " + damage + ", " + used + " bottles used)"
				: used > 20 ? used + " bottles used for 105 XP (expected ~15)" : null;
		};
		add("ManXP", ManXP.class, Style.Blatant, 200, c -> {
			damagedArmor.accept(c);
			set(module(ManXP.class), "MendKey", "key.keyboard.h");
		}, c -> {
			if (c.tick == 3) {
				Redline.EVENTS.post(new KeyInputEvent(InputConstants.getKey("key.keyboard.h"), InputConstants.PRESS, false));
			}
		}, mended);
		for (Style style : Style.values()) {
			add("AutoXP " + style, AutoXP.class, style, 200, c -> {
				damagedArmor.accept(c);
				set(module(AutoXP.class), "Threshold", "90");
			}, null, mended);
		}
		// InvManager: the hotbar is full of dirt, so the sword, pearls and junk land in the main inventory.
		for (Style style : Style.values()) {
			add("InvManager " + style, InvManager.class, style, 120, c -> {
				give("dirt 576");
				give("diamond_sword");
				give("ender_pearl 16");
				give("rotten_flesh 5");
			}, null, c -> {
				var inv = mc().player.getInventory();
				return !inv.getItem(0).is(Items.DIAMOND_SWORD) ? "slot 1 holds " + inv.getItem(0).getItem()
					: !inv.getItem(2).is(Items.ENDER_PEARL) ? "slot 3 holds " + inv.getItem(2).getItem()
					: count(Items.ROTTEN_FLESH) > 0 ? "junk not dropped"
					: mc().gui.screen() != null ? "inventory left open" : null;
			});
		}
		// Profiles: save, change, load back, switch back (in memory: the harness keeps the file read-only).
		add("Profiles", null, null, 10, null, c -> {
			if (c.tick != 2) {
				return;
			}
			var config = Redline.config();
			String home = config.activeProfile();
			set(module(Speed.class), "Multiplier", "1.50");
			config.saveAs("redline-test");
			set(module(Speed.class), "Multiplier", "2.00");
			config.switchProfile("redline-test");
			c.data.put("loaded", module(Speed.class).getSetting("Multiplier").display());
			config.switchProfile(home);
			c.data.put("back", module(Speed.class).getSetting("Multiplier").display());
			c.data.put("deleted", config.deleteProfile("redline-test"));
		}, c -> !"1.50".equals(c.data.get("loaded")) ? "loading the profile gave Multiplier " + c.data.get("loaded")
			: !"2.00".equals(c.data.get("back")) ? "switching back gave Multiplier " + c.data.get("back")
			: !Boolean.TRUE.equals(c.data.get("deleted")) ? "profile not deleted" : null);
		add("GhostConfig", null, null, 20, c -> {
			set(module(KillAura.class), "Style", "Blatant");
			module(Reach.class).setEnabled(true);
		}, c -> {
			if (c.tick == 3) {
				BuiltInConfigs.applyGhost();
			}
		}, c -> module(KillAura.class).style() != Style.Ghost ? "KillAura still " + module(KillAura.class).style()
			: module(Reach.class).isEnabled() ? "Reach (blatant) still on" : null);

		// ---- velocity jump reset, KillAura timing/mace/throws, W-tap, LookHit, wind charges, drain, backtrack, AC ----

		// Ghost Velocity presses the real jump key after a hit (the input packet must say "jump").
		add("Velocity Ghost JumpReset", Velocity.class, Style.Ghost, 140, c -> {
			vulnerable();
			summonZombie(1.5, false);
		}, c -> {
			LocalPlayer p = mc().player;
			if (p.hurtTime > 0 && p.input.keyPresses.jump()) {
				c.data.put("jumped", true);
			}
			if (p.hurtTime == 9) {
				c.data.merge("hits", 1, (a, b) -> (int) a + (int) b);
			}
		}, c -> c.data.containsKey("jumped") ? null
			: c.data.containsKey("hits") ? "no jump key after " + c.data.get("hits") + " hits" : "never got hit");
		// KillAura's random extra delay: with 0-100 ms on top of the cooldown, the gaps between hits vary.
		add("KillAura RandomDelay", KillAura.class, Style.Blatant, 120, c -> {
			set(module(KillAura.class), "MinDelay", "0");
			set(module(KillAura.class), "MaxDelay", "100");
			zombieAhead.accept(c);
			listen(c, AttackEvent.Post.class, e -> attackTicks(c).add(c.tick));
		}, null, c -> {
			List<Integer> ticks = attackTicks(c);
			java.util.Set<Integer> gaps = new java.util.TreeSet<>();
			for (int i = 1; i < ticks.size(); i++) {
				if (ticks.get(i - 1) > 0) {
					gaps.add(ticks.get(i) - ticks.get(i - 1)); // not the hits during setup (tick 0)
				}
			}
			return ticks.size() < 6 ? "only " + ticks.size() + " hits" : gaps.size() >= 2 ? null : "every gap was " + gaps + " ticks";
		});
		// KillAura Mace: hits mid-fall although the attack isn't charged (the cooldown is reset at the top).
		add("KillAura Mace", KillAura.class, Style.Blatant, 50, c -> {
			set(module(KillAura.class), "Mace", "true");
			give("mace");
			summonZombie(0, true);
			listen(c, AttackEvent.Pre.class, e -> {
				LocalPlayer p = mc().player;
				if (!p.onGround() && p.fallDistance >= 1.5 && p.getAttackStrengthScale(0.5f) < 0.9f) {
					c.data.put("airHit", p.getAttackStrengthScale(0.5f));
				}
			});
		}, c -> {
			if (c.tick == 1) {
				cmd("tp @p " + (X + 0.5) + " " + (Y + 7) + " " + (Z + 0.5) + " -90 90");
			}
			if (c.tick == 3) {
				mc().player.resetAttackStrengthTicker();
			}
		}, c -> c.data.containsKey("airHit") ? null : "no uncharged hit while falling");
		// KillAura ThrowTurn: the head holds the zombie (+X), you look -Z and right-click a pearl. The use
		// packet must not come right after a rotation 90° away (a snap): the head turns to your view first.
		add("KillAura ThrowTurn", KillAura.class, Style.Blatant, 40, c -> {
			give("ender_pearl 4");
			zombieAhead.accept(c);
			listen(c, PacketEvent.Sent.class, e -> {
				if (e.packet() instanceof ServerboundUseItemPacket use) {
					c.data.put("snap", RotationUtil.angle(Redline.rotations().serverRotation(), new Rotation(use.yRot(), use.xRot())));
				}
			});
		}, c -> {
			if (c.tick == 1) {
				cmd("tp @p " + (X + 0.5) + " " + (Y + 1) + " " + (Z + 0.5) + " 180 -20");
			}
			if (c.tick == 10) {
				((MinecraftAccessor) mc()).redline$startUseItem();
			}
		}, c -> {
			Float snap = (Float) c.data.get("snap");
			return snap == null ? "no pearl thrown" : snap <= 50 ? null : String.format("head snapped %.0f° for the throw", snap);
		});
		// W-tap: hitting while walking forward lets go of forward briefly, then presses it again.
		add("Strafe WTap", Strafe.class, null, 60, c -> {
			set(module(Strafe.class), "AirControl", "false");
			set(module(Strafe.class), "WTap", "true");
			set(module(Strafe.class), "WTapPlayersOnly", "false");
			set(module(Strafe.class), "WTapOnlySprinting", "false");
			forward.accept(c);
			companion(c, KillAura.class, "Style", "Blatant");
			zombieAhead.accept(c);
		}, c -> {
			if (!mc().options.keyUp.isDown()) {
				c.data.put("released", true);
			} else if (c.data.containsKey("released")) {
				c.data.put("pressedAgain", true);
			}
		}, c -> !c.data.containsKey("released") ? "forward never let go" : c.data.containsKey("pressedAgain") ? null : "forward not pressed again");
		// LookHit: one key turns (silently) to a husk off to the side, hits it, turns back; the camera stays.
		add("LookHit", LookHit.class, null, 30, c -> {
			cmd("summon husk " + (X + 3.0) + " " + (Y + 1) + " " + (Z + 1.5) + " {NoAI:1b,PersistenceRequired:1b}");
			set(module(LookHit.class), "HitKey", "key.keyboard.j");
		}, c -> {
			if (c.tick == 3) {
				c.data.put("yaw", mc().player.getYRot());
				Redline.EVENTS.post(new KeyInputEvent(InputConstants.getKey("key.keyboard.j"), InputConstants.PRESS, false));
			}
		}, c -> {
			String hurt = zombieHurt(c);
			float moved = Math.abs(Mth.wrapDegrees(mc().player.getYRot() - (float) c.data.getOrDefault("yaw", 0f)));
			return hurt != null ? hurt : moved > 0.01f ? String.format("camera moved %.1f°", moved) : null;
		});
		// WindChargeAura: a wind charge flies at you from the side (+X); hit, it must fly where you look (-Z).
		add("WindChargeAura", WindChargeAura.class, Style.Blatant, 40, null, c -> {
			if (c.tick == 1) {
				cmd("tp @p " + (X + 0.5) + " " + (Y + 1) + " " + (Z + 0.5) + " 180 0");
			}
			if (c.tick == 4) {
				cmd("summon wind_charge " + (X + 7.5) + " " + (Y + 2.6) + " " + (Z + 0.5) + " {Motion:[-0.5d,0d,0d],acceleration_power:0d}");
			}
			for (var charge : mc().level.getEntitiesOfClass(net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.WindCharge.class,
				new AABB(X - 20, Y - 5, Z - 20, X + 20, Y + 20, Z + 20))) {
				if (charge.getDeltaMovement().z < -0.3) {
					c.data.put("deflected", true);
				}
			}
		}, c -> c.data.containsKey("deflected") ? null : "the charge wasn't sent where you look");
		// AutoDrain: water sits on a cobweb (in the floor, so it can't spread): scoop it, or web it over.
		Consumer<Ctx> wetWeb = c -> {
			set(module(AutoDrain.class), "Where", "Anywhere");
			cmd("setblock " + (X + 2) + " " + (Y - 1) + " " + Z + " cobweb");
			cmd("setblock " + (X + 2) + " " + Y + " " + Z + " water");
		};
		for (Style style : Style.values()) {
			add("AutoDrain " + style, AutoDrain.class, style, 40, c -> { give("bucket"); wetWeb.accept(c); }, null, c -> {
				boolean drained = mc().level.getFluidState(new BlockPos(X + 2, Y, Z)).isEmpty();
				cmd("setblock " + (X + 2) + " " + (Y - 1) + " " + Z + " stone");
				return !drained ? "water still there" : count(Items.WATER_BUCKET) == 0 ? "no water bucket" : null;
			});
		}
		add("AutoDrain PlaceWeb", AutoDrain.class, Style.Blatant, 40, c -> { give("cobweb 4"); wetWeb.accept(c); }, null, c -> {
			boolean webbed = mc().level.getBlockState(new BlockPos(X + 2, Y, Z)).is(Blocks.COBWEB);
			cmd("setblock " + (X + 2) + " " + (Y - 1) + " " + Z + " stone");
			return webbed ? null : "no cobweb placed into the water";
		});
		// PearlFollow needs another player's pearl, which singleplayer can't make: just check it runs.
		smoke(PearlFollow.class, Style.Ghost, c -> give("ender_pearl 4"));
		// Backtrack: a husk walks +Z at 0.1 b/tick; with 300 ms held, the client copy trails the server's.
		add("Backtrack", Backtrack.class, null, 50, c -> {
			set(module(Backtrack.class), "MinDelay", "300");
			set(module(Backtrack.class), "MaxDelay", "300");
			set(module(Backtrack.class), "OnlyWhileFighting", "false");
			set(module(Backtrack.class), "Hostiles", "true");
			summonZombie(2, true);
		}, c -> {
			cmd("execute as @e[type=husk,x=" + X + ",y=" + Y + ",z=" + Z + ",distance=..20] at @s run tp @s ~ ~ ~0.1");
			Zombie z = zombie();
			IntegratedServer server = mc().getSingleplayerServer();
			if (c.tick > 20 && z != null && server != null) {
				var real = server.overworld().getEntity(z.getUUID());
				if (real != null) {
					c.data.merge("lag", real.getZ() - z.getZ(), (a, b) -> (double) a + (double) b);
					c.data.merge("n", 1, (a, b) -> (int) a + (int) b);
				}
			}
		}, c -> {
			if (!c.data.containsKey("n")) {
				return "no samples";
			}
			double lag = (double) c.data.get("lag") / (int) c.data.get("n");
			return lag > 0.35 ? null : String.format("client copy only %.2f blocks behind", lag);
		});
		// AC target: caps a number and Style on read, holds off blatant-only modules, and restores both.
		add("AntiCheat target", null, null, 10, null, c -> {
			if (c.tick != 2) {
				return;
			}
			var acs = Redline.antiCheats();
			Module aura = module(KillAura.class);
			set(aura, "Range", "4.50");
			set(aura, "Style", "Blatant");
			acs.create("redline-test").limits().put("KillAura.Range", 3.0);
			acs.select("redline-test");
			module(Strafe.class).setEnabled(true);
			c.data.put("limited", aura.getSetting("Range").display() + " " + aura.style() + " " + module(Strafe.class).isSuspended());
			acs.select("");
			c.data.put("restored", aura.getSetting("Range").display() + " " + aura.style() + " " + module(Strafe.class).isSuspended());
			module(Strafe.class).setEnabled(false);
			acs.delete("redline-test");
			aura.settings().forEach(Setting::reset);
		}, c -> !"3.00 Ghost true".equals(c.data.get("limited")) ? "with the target: " + c.data.get("limited")
			: !"4.50 Blatant false".equals(c.data.get("restored")) ? "after: " + c.data.get("restored") : null);
		smoke(AimBot.class, null, c -> set(module(AimBot.class), "Mode", "Assist"));

		// AutoMace KillHit: a 4-health husk in front; AutoMace hits it with the mace by itself (you hold a sword).
		for (boolean crosshair : new boolean[] {false, true}) { // silent aim (default) and RequireCrosshair
			add("AutoMace KillHit " + (crosshair ? "crosshair" : "silent aim"), AutoMace.class, null, 80, c -> {
				set(module(AutoMace.class), "RequireCrosshair", String.valueOf(crosshair));
				give("diamond_sword");
				give("mace");
				cmd("summon husk " + (X + 2.5) + " " + (Y + 1) + " " + (Z + 0.5) + " {NoAI:1b,PersistenceRequired:1b,Health:4f}");
			}, c -> {
				if (c.tick == 1) {
					set(module(AutoMace.class), "KillHit", "true"); // only now, so the hit happens while it's watched
					set(module(AutoMace.class), "WaitForCharge", "true"); // a 4-health husk needs the charged hit
				}
				if (mc().player.getMainHandItem().is(Items.MACE)) {
					c.data.merge("maceInHand", 1, (a, b) -> (int) a + (int) b);
				}
			}, c -> {
				Zombie z = zombie();
				return z != null && z.isAlive() ? "husk still alive (health " + z.getHealth() + ")"
					: (int) c.data.getOrDefault("maceInHand", 0) < 2 ? "mace never visibly in hand"
					: mc().player.getMainHandItem().is(Items.DIAMOND_SWORD) ? null : "sword not reselected";
			});
		}
		// AutoMace ElytraSwap: gliding in a dive at a husk, the chestplate goes on before reaching it, the mace
		// hits, the elytra comes back.
		add("AutoMace ElytraSwap", AutoMace.class, null, 80, c -> {
			set(module(AutoMace.class), "ElytraSwap", "true");
			set(module(AutoMace.class), "Reglide", "false");
			set(module(AutoMace.class), "SwapAhead", "10");
			cmd("item replace entity @p armor.chest with elytra");
			give("mace");
			give("diamond_chestplate");
			cmd("summon husk " + (X + 3.0) + " " + (Y + 1) + " " + (Z + 0.5) + " {NoAI:1b,PersistenceRequired:1b}");
		}, c -> {
			LocalPlayer p = mc().player;
			if (c.tick == 1) {
				cmd("tp @p " + (X + 0.5) + " " + (Y + 16) + " " + (Z + 0.5) + " -90 65");
			}
			if (c.tick >= 4 && c.tick <= 12 && !p.isFallFlying() && !c.data.containsKey("glided") && p.tryToStartFallFlying()) {
				mc().getConnection().send(new net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket(p,
					net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
			}
			if (p.isFallFlying()) {
				c.data.put("glided", true);
				Zombie z = zombie();
				if (z != null) {
					double d = Math.sqrt(z.getBoundingBox().distanceToSqr(p.getEyePosition()));
					if (d < (double) c.data.getOrDefault("closest", 99.0)) {
						c.data.put("closest", d);
						c.data.put("at", String.format("tick %d, vy %.2f, pos %.1f %.1f", c.tick, p.getDeltaMovement().y, p.getX() - X, p.getY() - Y));
					}
				}
			}
			if (c.data.containsKey("glided") && p.getItemBySlot(EquipmentSlot.CHEST).is(Items.DIAMOND_CHESTPLATE)) {
				c.data.put("swapped", true);
			}
		}, c -> {
			if (!c.data.containsKey("glided")) {
				return "never glided";
			}
			if (!c.data.containsKey("swapped")) {
				return String.format("chestplate never put on (closest %.1f at %s)", (double) c.data.getOrDefault("closest", 99.0), c.data.get("at"));
			}
			String hurt = zombieHurt(c);
			return hurt != null ? "swapped, but " + hurt
				: !mc().player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA) ? "elytra not back on" : null;
		});
		// KillAura Ghost while walking past a zombie off to the side (MoveFix keeps keys and silent head consistent).
		for (String fix : List.of("true", "false")) {
			add("KillAura Ghost walking MoveFix" + fix, KillAura.class, Style.Ghost, 80, c -> {
				set(module(KillAura.class), "FOV", "180");
				companion(c, Rotations.class, "MoveFix", fix);
				cmd("summon husk " + (X + 5.5) + " " + (Y + 1) + " " + (Z + 2.0) + " {NoAI:1b,PersistenceRequired:1b}");
				forward.accept(c);
				hold(c, mc().options.keySprint);
				listen(c, AttackEvent.Post.class, e -> c.data.merge("hits", 1, (a, b) -> (int) a + (int) b));
			}, c -> {
				if (Boolean.getBoolean("redline.devTestDebug") && c.tick % 2 == 0) {
					LocalPlayer p = mc().player;
					Redline.LOGGER.info("[DevTest] t{} pos {} {} cam {} head {} keys {} sprint {}", c.tick,
						String.format("%.2f", p.getX() - X), String.format("%.2f", p.getZ() - Z), String.format("%.0f", p.getYRot()),
						String.format("%.0f", Redline.rotations().serverRotation().yaw()), p.input.keyPresses, p.isSprinting());
				}
			}, c -> c.data.containsKey("hits") ? null : "no hits while walking past");
		}
		// CritTiming WhenAirborne: jumping in place in front of a zombie, every hit lands on the ground or while
		// falling — none on the way up — and some land in the air (it waits for the fall, not just the ground).
		for (Class<? extends Module> type : List.<Class<? extends Module>>of(KillAura.class, TriggerBot.class)) {
			add(type.getSimpleName() + " CritTiming", type, type == KillAura.class ? Style.Blatant : null, 120, c -> {
				set(module(type), "CritTiming", "WhenAirborne");
				zombieAhead.accept(c);
				// Looking a bit down: the crosshair stays on the zombie through the whole jump (TriggerBot needs it).
				cmd("tp @p " + (X + 0.5) + " " + (Y + 1) + " " + (Z + 0.5) + " -90 25");
				hold(c, mc().options.keyJump);
				listen(c, AttackEvent.Pre.class, e -> {
					LocalPlayer p = mc().player;
					c.data.merge("hits", 1, (a, b) -> (int) a + (int) b);
					if (!p.onGround() && p.getDeltaMovement().y >= 0) {
						c.data.merge("rising", 1, (a, b) -> (int) a + (int) b);
					} else if (!p.onGround()) {
						c.data.merge("falling", 1, (a, b) -> (int) a + (int) b);
					}
				});
			}, null, c -> {
				int hits = (int) c.data.getOrDefault("hits", 0);
				int rising = (int) c.data.getOrDefault("rising", 0);
				int falling = (int) c.data.getOrDefault("falling", 0);
				return hits < 2 ? "only " + hits + " hits" : rising > 0 ? rising + " of " + hits + " hits on the way up"
					: falling == 0 ? "no hit while falling (" + hits + " hits)" : null;
			});
		}
		// AutoMace ignores ordinary jumps entirely: jumping in place next to a (killable-looking) zombie with
		// SwitchEarly and KillHit on, the mace never comes out and no hit goes out.
		add("AutoMace ignores jumps", AutoMace.class, null, 80, c -> {
			set(module(AutoMace.class), "KillHit", "true");
			give("diamond_sword");
			give("mace");
			summonZombie(2, true);
			hold(c, mc().options.keyJump);
			listen(c, AttackEvent.Pre.class, e -> c.data.merge("hits", 1, (a, b) -> (int) a + (int) b));
		}, c -> {
			if (!mc().player.onGround() && mc().player.getMainHandItem().is(Items.MACE)) {
				c.data.put("maceOut", true);
			}
		}, c -> c.data.containsKey("maceOut") ? "the mace came out on a normal jump"
			: c.data.containsKey("hits") ? c.data.get("hits") + " hits on normal jumps" : null);
		// WindJump SameTick: the wind charge goes out while still on the ground, in the jump's own tick.
		add("WindJump SameTick", WindJump.class, null, 40, c -> {
			give("mace");
			give("wind_charge 8");
			hold(c, mc().options.keyJump);
			listen(c, PacketEvent.Sent.class, e -> {
				if (e.packet() instanceof ServerboundUseItemPacket) {
					c.data.putIfAbsent("thrownOnGround", mc().player.onGround());
				}
			});
		}, ModuleTest::trackHighestY, c -> !c.data.containsKey("thrownOnGround") ? "no wind charge thrown"
			: !Boolean.TRUE.equals(c.data.get("thrownOnGround")) ? "thrown after leaving the ground"
			: rise(c) > 1.6 ? null : String.format("rose only %.2f blocks (a plain jump is 1.25)", rise(c)));
		// PearlCatcher UpOnly: you throw while looking ahead; the pearl goes straight up and gets caught.
		add("PearlCatcher UpOnly", PearlCatcher.class, null, 80, c -> {
			set(module(PearlCatcher.class), "UpOnly", "true");
			give("ender_pearl 4");
			give("wind_charge 16");
		}, c -> {
			if (c.tick == 5) {
				((MinecraftAccessor) mc()).redline$startUseItem(); // your right click, looking straight ahead
			}
			for (var pearl : mc().level.getEntitiesOfClass(net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl.class,
				new AABB(X - 20, Y - 5, Z - 20, X + 20, Y + 60, Z + 20))) {
				c.data.putIfAbsent("pearlVelocity", pearl.getDeltaMovement());
			}
			trackHighestY(c);
		}, c -> {
			Vec3 v = (Vec3) c.data.get("pearlVelocity");
			return v == null ? "no pearl thrown" : v.horizontalDistance() > 0.3 ? String.format("pearl not thrown up (horizontal %.2f)", v.horizontalDistance())
				: rise(c) >= 3 ? null : String.format("not caught: rose only %.1f blocks", rise(c));
		});
		// PearlCatcher at speed: sprinting, the wind charge inherits your movement — the catch must still land.
		add("PearlCatcher sprinting", PearlCatcher.class, null, 80, c -> {
			give("ender_pearl 4");
			give("wind_charge 16");
			forward.accept(c);
			hold(c, mc().options.keySprint);
		}, c -> {
			if (c.tick == 1) {
				cmd("tp @p " + (X + 0.5) + " " + (Y + 1) + " " + (Z + 0.5) + " -90 -65");
			}
			if (c.tick == 12) {
				mc().gameMode.useItem(mc().player, InteractionHand.MAIN_HAND);
			}
			trackHighestY(c);
		}, c -> rise(c) >= 3 ? null : String.format("not caught while sprinting: rose only %.1f blocks", rise(c)));
		// LagbackAlert + your own pearl: you throw a pearl (straight up, so it doesn't land during the test), then a
		// teleport puts you back exactly where you stood — what a setback looks like. IgnoreOwnPearls off: it counts
		// (1). On: the throw's window swallows it (0).
		for (boolean ignore : new boolean[] {true, false}) add("LagbackAlert own pearl ignore=" + ignore, null, null, 40, c -> {
			set(module(dev.redline.module.client.LagbackAlert.class), "IgnoreOwnPearls", String.valueOf(ignore));
			give("ender_pearl 4");
			cmd("tp @p " + (X + 0.5) + " " + (Y + 1) + " " + (Z + 0.5) + " -90 -90"); // looking straight up (in the setup)
		}, c -> {
			if (c.tick == 2) {
				c.data.put("before", dev.redline.module.client.LagbackAlert.total());
			}
			if (c.tick == 8) {
				c.data.put("pearls", count(Items.ENDER_PEARL));
				mc().gameMode.useItem(mc().player, InteractionHand.MAIN_HAND);
			}
			if (c.tick == 11) {
				cmd("tp @p " + (X + 0.5) + " " + (Y + 1) + " " + (Z + 0.5)); // back to where you stood: a setback
			}
		}, c -> {
			int seen = dev.redline.module.client.LagbackAlert.total() - (int) c.data.getOrDefault("before", 0);
			return count(Items.ENDER_PEARL) >= (int) c.data.getOrDefault("pearls", 4) ? "no pearl thrown"
				: ignore ? (seen == 0 ? null : seen + " lagback(s) right after your own pearl with IgnoreOwnPearls on")
				: (seen == 1 ? null : seen + " lagback(s) for a setback after your own pearl with IgnoreOwnPearls off (expected 1)");
		});
		// LagbackAlert: a teleport somewhere new (pearl, /tp) isn't a lagback; one back to where you just were is.
		add("LagbackAlert", null, null, 30, null, c -> {
			if (c.tick == 2) {
				c.data.put("before", dev.redline.module.client.LagbackAlert.total());
			}
			if (c.tick == 4) {
				cmd("tp @p " + (X + 2.5) + " " + (Y + 1) + " " + (Z + 0.5)); // somewhere new
			}
			if (c.tick == 14) {
				cmd("tp @p " + (X + 0.5) + " " + (Y + 1) + " " + (Z + 0.5)); // back where you were: a setback
			}
		}, c -> {
			int seen = dev.redline.module.client.LagbackAlert.total() - (int) c.data.getOrDefault("before", 0);
			return seen == 1 ? null : seen + " lagbacks seen (expected 1: only the teleport back)";
		});
		// BreachSwap (attribute swap): sword in hand, KillAura hits an armored husk. The packets must go
		// "mace slot" -> attack -> (a movement or tick-end packet) -> "sword slot", your own hand must never show the mace,
		// and the swap must not happen against a bare husk.
		for (boolean armored : new boolean[] {true, false}) {
			add("BreachSwap attribute " + (armored ? "armored" : "bare"), BreachSwap.class, null, 60, c -> {
				set(module(BreachSwap.class), "Swap", "Attribute");
				give("diamond_sword");
				give("mace[enchantments={breach:4}]");
				cmd("summon husk " + (X + 2.5) + " " + (Y + 1) + " " + (Z + 0.5) + " {NoAI:1b,PersistenceRequired:1b}");
				if (armored) {
					cmd("item replace entity @e[type=husk,x=" + X + ",y=" + Y + ",z=" + Z + ",distance=..10,limit=1] armor.chest with diamond_chestplate");
				}
				companion(c, KillAura.class, "Style", "Blatant");
				listen(c, PacketEvent.Send.class, e -> {
					var packet = e.packet();
					List<String> seq = packetLog(c);
					if (packet instanceof net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket slot) {
						seq.add("S" + slot.getSlot());
					} else if (packet instanceof net.minecraft.network.protocol.game.ServerboundAttackPacket) {
						seq.add("A");
					} else if (packet instanceof net.minecraft.network.protocol.game.ServerboundMovePlayerPacket
						|| packet instanceof net.minecraft.network.protocol.game.ServerboundClientTickEndPacket) {
						seq.add("M"); // a window boundary: a movement packet, or tick-end when standing still
					}
				});
			}, c -> {
				if (mc().player.getMainHandItem().is(Items.MACE)) {
					c.data.put("maceInHand", true);
				}
			}, c -> {
				String log = String.join(" ", packetLog(c));
				if (c.data.containsKey("maceInHand")) {
					return "your hand showed the mace";
				}
				if (!armored) {
					return log.contains("S1") ? "swapped against a bare target: " + log : null;
				}
				// The first swap: S1 before the first attack, S0 only after a movement packet.
				String firstSwap = log.contains("S1") ? log.substring(log.indexOf("S1")) : "";
				String afterAttack = firstSwap.contains(" A") ? firstSwap.substring(firstSwap.indexOf(" A")) : "";
				int back = afterAttack.indexOf("S0");
				boolean backAfterMovement = back > 0 && afterAttack.substring(0, back).contains("M");
				return !log.contains("S1") ? "no swap to the mace slot: " + log
					: !backAfterMovement ? "swap back not after a movement packet: " + firstSwap
					: null;
			});
		}
		// The visible variant: the mace really comes out for the hit and the sword returns.
		add("BreachSwap visible", BreachSwap.class, null, 60, c -> {
			give("diamond_sword");
			give("mace[enchantments={breach:4}]");
			cmd("summon husk " + (X + 2.5) + " " + (Y + 1) + " " + (Z + 0.5) + " {NoAI:1b,PersistenceRequired:1b}");
			cmd("item replace entity @e[type=husk,x=" + X + ",y=" + Y + ",z=" + Z + ",distance=..10,limit=1] armor.chest with diamond_chestplate");
			companion(c, KillAura.class, "Style", "Blatant");
			listen(c, AttackEvent.Pre.class, e -> c.data.merge("hits", 1, (a, b) -> (int) a + (int) b));
		}, c -> {
			if (mc().player.getMainHandItem().is(Items.MACE)) {
				c.data.merge("maceInHand", 1, (a, b) -> (int) a + (int) b);
			}
		}, c -> {
			// Out for exactly one tick per hit: seen in hand, never for long stretches.
			int ticks = (int) c.data.getOrDefault("maceInHand", 0);
			int hits = (int) c.data.getOrDefault("hits", 0);
			return ticks < 1 ? "the Breach mace never came out" : hits > 0 && ticks > hits * 2 ? "the mace stayed out too long: " + ticks + " ticks for " + hits + " hits"
				: !mc().player.getMainHandItem().is(Items.DIAMOND_SWORD) ? "sword not back" : null;
		});
		// AutoTotem under lag: F is only a packet, so the server's answer arrives late (PingSpoof, 600 ms). The
		// module must press F once and wait; a second F would swap the totem back out of the offhand.
		add("AutoTotem lag Ghost", AutoTotem.class, Style.Ghost, 100, c -> {
			give("diamond_sword");
			give("totem_of_undying"); // hotbar slot 2
			companion(c, PingSpoof.class, "Style", "Blatant", "Packets", "All", "Delay", "600");
			listen(c, PacketEvent.Send.class, e -> {
				if (e.packet() instanceof net.minecraft.network.protocol.game.ServerboundPlayerActionPacket a
					&& a.getAction() == net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND) {
					c.data.merge("swaps", 1, (x, y) -> (int) x + (int) y);
				}
			});
		}, null, c -> {
			int swaps = (int) c.data.getOrDefault("swaps", 0);
			return swaps != 1 ? swaps + " F presses (expected exactly 1)"
				: !mc().player.getOffhandItem().is(Items.TOTEM_OF_UNDYING) ? "the totem isn't in the offhand at the end" : null;
		});
		// The inventory a module opened gets closed again. (1) AutoTotem at low health (below CloseHealth) used to
		// wait for the next pop forever; KeepOpen limits that. (2) Two modules sharing one open screen: it stays
		// until both are done, then closes (neither used to close a screen the other had opened).
		add("AutoTotem low health closes", AutoTotem.class, Style.Ghost, 160, c -> {
			vulnerable();
			set(module(AutoTotem.class), "KeepOpen", "20");
			set(module(AutoTotem.class), "CloseHealth", "40"); // never "safe": only KeepOpen can close it
			give("stone 576");
			give("totem_of_undying 2");
			module(AutoTotem.class).setEnabled(false); // switched on at tick 2, so the work happens in the run
		}, c -> {
			if (c.tick == 2) {
				cmd("damage @p 12 minecraft:generic"); // health 8: below CloseHealth (12)
				module(AutoTotem.class).setEnabled(true);
			}
			if (mc().gui.screen() != null) {
				c.data.put("wasOpen", true);
			}
		}, c -> !mc().player.getOffhandItem().is(Items.TOTEM_OF_UNDYING) ? "no totem in offhand"
			: !c.data.containsKey("wasOpen") ? "the inventory never opened (the test needs it to)"
			: mc().gui.screen() != null ? "inventory still open at low health" : null);
		add("Inventory shared by AutoTotem+InvManager", InvManager.class, Style.Ghost, 220, c -> {
			give("stone 576");
			give("totem_of_undying 2");
			give("rotten_flesh 5");
			set(module(AutoTotem.class), "Style", "Ghost");
			c.companions.add(module(AutoTotem.class)); // switched off and reset at the end
			module(InvManager.class).setEnabled(false);
			c.data.put("wasOpen", false);
		}, c -> {
			if (c.tick == 2) {
				module(AutoTotem.class).setEnabled(true);
				module(InvManager.class).setEnabled(true);
			}
			if (mc().gui.screen() != null) {
				c.data.put("wasOpen", true);
			}
		}, c -> !mc().player.getOffhandItem().is(Items.TOTEM_OF_UNDYING) ? "no totem in offhand"
			: count(Items.ROTTEN_FLESH) > 0 ? "junk not dropped"
			: !Boolean.TRUE.equals(c.data.get("wasOpen")) ? "the inventory never opened"
			: mc().gui.screen() != null ? "inventory left open" : null);
		// PearlCatcher AimSpeed 0 (instant) tells the user: the HUD says so, and a notification appears.
		add("PearlCatcher instant notice", PearlCatcher.class, null, 10, c -> set(module(PearlCatcher.class), "AimSpeed", "5"), c -> {
			if (c.tick == 2) {
				set(module(PearlCatcher.class), "AimSpeed", "0");
			}
		}, c -> !String.valueOf(module(PearlCatcher.class).hudInfo()).startsWith("instant") ? "the HUD doesn't say instant: " + module(PearlCatcher.class).hudInfo()
			: dev.redline.ui.Notifications.toastCount("PearlCatcher: instant aim") < 1 ? "no notification for AimSpeed 0" : null);
		// Notifications are independent: turning a module on and off quickly leaves both cards (each with its
		// own timer) instead of the second replacing the first.
		add("Notifications both toggles", null, null, 6, null, c -> {
			if (c.tick == 2) {
				Module m = module(Sprint.class);
				int before = dev.redline.ui.Notifications.toastCount(m.name());
				m.setEnabled(true);
				dev.redline.ui.Notifications.toggled(m);
				m.setEnabled(false);
				dev.redline.ui.Notifications.toggled(m);
				c.data.put("added", dev.redline.ui.Notifications.toastCount(m.name()) - before);
			}
		}, c -> (int) c.data.getOrDefault("added", 0) == 2 ? null : c.data.get("added") + " card(s) for two toggles (expected 2)");
		// Mouse-button binds: every spelling parses to the same button and shows as mouse.N; a press of that
		// button (the event the MouseHandler mixin posts) toggles the bound module, a different button doesn't.
		add("Mouse binds", null, null, 8, null, c -> {
			if (c.tick != 2) {
				return;
			}
			Module sprint = module(Sprint.class);
			var bind = sprint.bind();
			StringBuilder problems = new StringBuilder();
			for (String spelling : List.of("mouse.4", "mouse4", "key.mouse.4", "Mouse 4")) {
				bind.parse(spelling);
				if (!"mouse.4".equals(bind.display())) {
					problems.append(spelling).append("->").append(bind.display()).append(' ');
				}
			}
			bind.parse("mouse.middle");
			if (!"mouse.middle".equals(bind.display())) {
				problems.append("middle->").append(bind.display()).append(' ');
			}
			bind.parse("mouse.4");
			var bound = bind.get();
			var another = InputConstants.getKey("key.mouse.5");
			boolean before = sprint.isEnabled();
			Redline.EVENTS.post(new KeyInputEvent(another, InputConstants.PRESS, false)); // another button
			boolean other = sprint.isEnabled();
			Redline.EVENTS.post(new KeyInputEvent(bound, InputConstants.PRESS, false)); // the bound one
			boolean after = sprint.isEnabled();
			// And through the game's own mouse handler (the mixin): a side-button press with nothing else bound.
			sprint.setEnabled(false);
			boolean beforeReal = sprint.isEnabled();
			mc().mouseHandler.onButton(mc().getWindow().handle(), new net.minecraft.client.input.MouseButtonInfo(bound.getValue(), 0), InputConstants.PRESS);
			c.data.put("viaMouseHandler", !beforeReal && sprint.isEnabled());
			bind.parse("none");
			sprint.setEnabled(false);
			c.data.put("problems", problems.toString().trim());
			c.data.put("toggled", before == other && after != before);
			c.data.put("seen", "before=" + before + " other=" + other + " after=" + after + " bound=" + bound.getName() + " another=" + another.getName());
		}, c -> !((String) c.data.getOrDefault("problems", "x")).isEmpty() ? "name parsing: " + c.data.get("problems")
			: !Boolean.TRUE.equals(c.data.get("toggled")) ? "the mouse button press didn't toggle only the bound module: " + c.data.get("seen")
			: !Boolean.TRUE.equals(c.data.get("viaMouseHandler")) ? "a real MouseHandler.onButton press didn't toggle it (the mixin isn't posting)" : null);
		// .config: the built-in ghost config loads by name and by the old .preset / .profile spellings; saved configs
		// round-trip; built-in names are protected.
		add("Config command", null, null, 10, null, c -> {
			if (c.tick != 2) {
				return;
			}
			var manager = Redline.commands();
			StringBuilder problems = new StringBuilder();
			set(module(KillAura.class), "Style", "Blatant");
			manager.dispatch("preset ghost");
			if (module(KillAura.class).style() != Style.Ghost) {
				problems.append("`.preset ghost` didn't apply ghost; ");
			}
			set(module(KillAura.class), "Style", "Blatant");
			manager.dispatch("config load ghost");
			if (module(KillAura.class).style() != Style.Ghost) {
				problems.append("`.config load ghost` didn't apply ghost; ");
			}
			String home = Redline.config().activeProfile();
			set(module(Speed.class), "Multiplier", "1.50");
			manager.dispatch("config save redline-test-cfg");
			set(module(Speed.class), "Multiplier", "2.00");
			manager.dispatch("config redline-test-cfg"); // plain name loads too
			if (!"1.50".equals(module(Speed.class).getSetting("Multiplier").display())) {
				problems.append("saved config didn't load back; ");
			}
			manager.dispatch("config " + home);
			manager.dispatch("profile delete redline-test-cfg"); // old spelling
			if (Redline.config().profiles().contains("redline-test-cfg")) {
				problems.append("`.profile delete` left the config; ");
			}
			module(KillAura.class).settings().forEach(Setting::reset);
			c.data.put("problems", problems.toString());
		}, c -> ((String) c.data.getOrDefault("problems", "no run")).isEmpty() ? null : (String) c.data.get("problems"));
		// AntiVanish: the reasons logic on your own player (the harness can't spawn another real player): ordinary
		// -> none; invisible -> "invisible"; spectator -> "spectator". The module itself runs through all of it.
		add("AntiVanish reasons", dev.redline.module.render.AntiVanish.class, null, 60, c -> {
			cmd("gamemode survival @p");
			cmd("effect clear @p minecraft:invisibility");
		}, c -> {
			LocalPlayer p = mc().player;
			var all = dev.redline.module.render.AntiVanish.reasons(p, true, true, false);
			if (c.tick == 5) {
				c.data.put("ordinary", all.toString());
				cmd("effect give @p minecraft:invisibility 30 0 true");
			}
			if (c.tick == 20) {
				c.data.put("invisible", all.toString());
				cmd("effect clear @p minecraft:invisibility");
				cmd("gamemode spectator @p");
			}
			if (c.tick == 40) {
				var info = mc().getConnection().getPlayerInfo(p.getUUID());
				c.data.put("spectator", all.toString() + " [isSpectator=" + p.isSpectator() + " mode=" + mc().gameMode.getPlayerMode()
					+ " tabMode=" + (info == null ? "no tab entry" : info.getGameMode()) + "]");
				cmd("gamemode survival @p");
			}
		}, c -> !"[]".equals(c.data.get("ordinary")) ? "ordinary player flagged: " + c.data.get("ordinary")
			: !String.valueOf(c.data.get("invisible")).contains("invisible") ? "invisible not detected: " + c.data.get("invisible")
			: !String.valueOf(c.data.get("spectator")).contains("spectator") ? "spectator not detected: " + c.data.get("spectator") : null);
		// InvMove Ghost: walks with your inventory open; with StopWhileHandling it stops while a module works in it
		// (the same signal AutoTotem/InvManager give), and keeps walking if the option is off.
		for (String variant : List.of("walks", "stops while handling", "keeps walking, option off")) {
			add("InvMove " + variant, InvMove.class, Style.Ghost, 50, c -> {
				set(module(InvMove.class), "StopWhileHandling", variant.contains("option off") ? "false" : "true");
				hold(c, mc().options.keyUp);
			}, c -> {
				if (c.tick == 2) {
					mc().gui.setScreen(new net.minecraft.client.gui.screens.inventory.InventoryScreen(mc().player));
				}
				if (variant.contains("handling") || variant.contains("option off")) {
					dev.redline.util.ModuleInventory.busy(c); // a module at work in it, every tick
				}
				if (c.tick == 12) {
					c.data.put("from", mc().player.position());
				}
			}, c -> {
				double moved = horizontal((Vec3) c.data.get("from"), mc().player.position());
				mc().gui.setScreen(null);
				return variant.equals("stops while handling") ? (moved <= 0.6 ? null : String.format("still walked %.2f blocks while a module worked", moved))
					: moved >= 2.0 ? null : String.format("only moved %.2f blocks with the inventory open", moved);
			});
		}
		// The real thing: AutoTotem opens the inventory and works in it; with InvMove on, you must not be walking
		// (no forward input) during that work.
		add("InvMove + AutoTotem stop", InvMove.class, Style.Ghost, 140, c -> {
			give("stone 576");
			give("totem_of_undying 2");
			hold(c, mc().options.keyUp);
			set(module(AutoTotem.class), "Style", "Ghost");
			c.companions.add(module(AutoTotem.class));
			module(AutoTotem.class).setEnabled(false);
		}, c -> {
			if (c.tick == 2) {
				module(AutoTotem.class).setEnabled(true);
			}
			boolean working = mc().gui.screen() instanceof net.minecraft.client.gui.screens.inventory.InventoryScreen
				&& dev.redline.util.ModuleInventory.isWorking();
			if (working) {
				int n = (int) c.data.merge("workTicks", 1, (a, b) -> (int) a + (int) b);
				if (n > 2 && mc().player.input.keyPresses.forward()) {
					c.data.merge("walked", 1, (a, b) -> (int) a + (int) b);
				}
			}
		}, c -> (int) c.data.getOrDefault("workTicks", 0) < 3 ? "AutoTotem never worked in the inventory (" + c.data.getOrDefault("workTicks", 0) + " ticks)"
			: (int) c.data.getOrDefault("walked", 0) > 0 ? "walking forward during " + c.data.get("walked") + " of " + c.data.get("workTicks") + " ticks of AutoTotem's work"
			: !mc().player.getOffhandItem().is(Items.TOTEM_OF_UNDYING) ? "no totem in offhand" : null);
		// AutoTotem speed: with no reaction delay the totem must be in the offhand within a few ticks of the module
		// turning on (tick 2) — OneTick for a hotbar totem, ClickWithoutOpening for one in the inventory (no screen).
		for (boolean closedClick : new boolean[] {false, true}) {
			add("AutoTotem fast " + (closedClick ? "ClickWithoutOpening" : "OneTick"), AutoTotem.class, Style.Ghost, 60, c -> {
				set(module(AutoTotem.class), "MinDelay", "0");
				set(module(AutoTotem.class), "MaxDelay", "0");
				if (closedClick) {
					set(module(AutoTotem.class), "ClickWithoutOpening", "true");
					give("stone 576"); // fills the hotbar: the totems land in the main inventory
				} else {
					set(module(AutoTotem.class), "OneTick", "true");
					give("diamond_sword");
				}
				give("totem_of_undying 2");
				module(AutoTotem.class).setEnabled(false);
			}, c -> {
				if (c.tick == 2) {
					module(AutoTotem.class).setEnabled(true);
				}
				if (mc().gui.screen() != null) {
					c.data.put("screenOpened", true);
				}
				if (!c.data.containsKey("at") && mc().player.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) {
					c.data.put("at", c.tick);
				}
			}, c -> {
				Integer at = (Integer) c.data.get("at");
				return at == null ? "no totem in offhand"
					: at - 2 > 5 ? "took " + (at - 2) + " ticks with no reaction delay (expected ≤ 5)"
					: closedClick && c.data.containsKey("screenOpened") ? "the inventory opened (ClickWithoutOpening should not)"
					: !closedClick && !mc().player.getMainHandItem().is(Items.DIAMOND_SWORD) && mc().player.getInventory().getSelectedSlot() != 0 ? "selected slot not restored" : null;
			});
		}
		add("AutoDisconnect", AutoDisconnect.class, null, 40, c -> set(module(AutoDisconnect.class), "Health", "40"), null,
			c -> "did not disconnect");
	}

	// ---- state machine ----------------------------------------------------------

	private static void tick() {
		Minecraft mc = mc();
		LocalPlayer player = mc.player;

		if (phase == Stage.Done) {
			return;
		}
		if (player == null || mc.level == null) {
			if (phase != Stage.WaitWorld) {
				onDisconnect(mc);
			}
			if (rejoinRequested && mc.gui.screen() != null && !(mc.gui.screen() instanceof net.minecraft.client.gui.screens.LevelLoadingScreen)) {
				rejoinRequested = false;
				mc.createWorldOpenFlows().openWorld(WORLD, () -> { });
			}
			return;
		}
		if (player.isDeadOrDying() || mc.gui.screen() instanceof net.minecraft.client.gui.screens.DeathScreen) {
			onDeath(player);
			return;
		}
		if (mc.gui.screen() != null && phase == Stage.WaitWorld) {
			return; // still loading
		}
		if (awaitingServer || mc.gui.screen() instanceof net.minecraft.client.gui.screens.LevelLoadingScreen) {
			return;
		}
		if (wait > 0) {
			wait--;
			return;
		}

		switch (phase) {
			case WaitWorld -> {
				phase = Stage.WorldSetup;
				// Commands like /fill silently fail on unloaded chunks: force-load the test area first.
				cmd("forceload add " + (X - 32) + " " + (Z - 32) + " " + (X + 32) + " " + (Z + 32));
				cmd("gamemode creative @p");
				cmd("tp @p " + (X + 0.5) + " " + (Y + 3) + " " + (Z + 0.5));
				barrier();
				wait = 40;
			}
			case WorldSetup -> {
				cmd("time set day");
				cmd("weather clear");
				buildPlatform();
				cmd("gamemode survival @p");
				barrier();
				phase = index >= tests.size() ? Stage.Done : Stage.Reset;
				wait = 10;
			}
			case Reset -> reset();
			case Setup -> startRun();
			case Run -> runTick();
			default -> {
			}
		}
	}

	private static void reset() {
		if (mc().gui.screen() != null) {
			mc().gui.setScreen(null); // e.g. an inventory a module left open
		}
		for (Module module : Redline.modules().all()) {
			if (module.category() != Category.Client) {
				module.setEnabled(false);
			}
		}
		cmd("kill @e[type=!player,x=" + X + ",y=" + Y + ",z=" + Z + ",distance=..60]");
		buildPlatform();
		cmd("clear @p");
		if (mc().player != null && mc().player.getInventory().getSelectedSlot() != 0) {
			InventoryUtil.selectSlot(0); // a module may have left another slot selected
		}
		cmd("effect clear @p");
		cmd("effect give @p instant_health 1 10 true");
		cmd("effect give @p saturation 1 10 true");
		// Keep the player alive between and during tests; damage tests remove this (vulnerable()).
		cmd("effect give @p resistance infinite 4 true");
		cmd("effect give @p fire_resistance infinite 0 true");
		cmd("tp @p " + (X + 0.5) + " " + (Y + 1) + " " + (Z + 0.5) + " -90 0");
		ctx = new Ctx();
		synchronized (errors) {
			errors.clear();
		}
		Test test = tests.get(index);
		if (test.style() != null) {
			set(module(test.module()), "Style", test.style().name());
		}
		if (test.module() != null) {
			module(test.module()).setEnabled(true);
		}
		try {
			test.setup().accept(ctx);
		} catch (RuntimeException e) {
			record(test, "FAIL", "setup threw " + e);
			next();
			return;
		}
		barrier();
		phase = Stage.Setup;
		wait = 20; // after the server ran everything: let entities/items reach the client
	}

	private static void buildPlatform() {
		cmd("fill " + (X - 25) + " " + Y + " " + (Z - 25) + " " + (X + 25) + " " + Y + " " + (Z + 25) + " stone");
		cmd("fill " + (X - 25) + " " + (Y + 1) + " " + (Z - 25) + " " + (X + 25) + " " + (Y + 10) + " " + (Z + 25) + " air");
	}

	private static int misplaced;

	private static void startRun() {
		Test test = tests.get(index);
		LocalPlayer player = mc().player;
		// Never measure anything off the platform.
		if (Math.abs(player.getX() - X) > 30 || Math.abs(player.getZ() - Z) > 30) {
			if (++misplaced > 3) {
				finishTestEarly(test, String.format("player not on the platform (at %.0f %.0f %.0f)", player.getX(), player.getY(), player.getZ()));
				return;
			}
			phase = Stage.Reset;
			wait = 20;
			return;
		}
		misplaced = 0;
		ctx.start = player.position();
		ctx.startHealth = player.getHealth();
		ctx.held.forEach(k -> { k.setDown(true); KeyUtil.simulateHeld(k, true); });
		runStartNanos = System.nanoTime();
		phase = Stage.Run;
	}

	private static void runTick() {
		Test test = tests.get(index);
		ctx.tick++;
		try {
			test.perTick().accept(ctx);
		} catch (RuntimeException e) {
			synchronized (errors) {
				errors.add("test tick: " + e);
			}
		}
		if (ctx.tick < test.ticks()) {
			return;
		}

		String failure;
		try {
			failure = test.check() == null ? null : test.check().apply(ctx);
		} catch (RuntimeException e) {
			failure = "check threw " + e;
		}
		finishTest(test, failure);
	}

	private static void finishTestEarly(Test test, String failure) {
		misplaced = 0;
		ctx.listeners.forEach(Redline.EVENTS::unsubscribe);
		ctx.held.forEach(k -> { k.setDown(false); KeyUtil.simulateHeld(k, false); });
		ctx.companions.forEach(m -> m.setEnabled(false));
		if (test.module() != null) {
			module(test.module()).setEnabled(false);
		}
		record(test, "FAIL", failure);
		next();
	}

	private static void finishTest(Test test, String failure) {
		ctx.held.forEach(k -> { k.setDown(false); KeyUtil.simulateHeld(k, false); });
		ctx.listeners.forEach(Redline.EVENTS::unsubscribe);
		if (test.module() != null) {
			Module module = module(test.module());
			module.setEnabled(false);
			module.settings().forEach(Setting::reset);
		}
		ctx.companions.forEach(m -> {
			m.setEnabled(false);
			m.settings().forEach(Setting::reset);
		});

		List<String> seen;
		synchronized (errors) {
			seen = List.copyOf(errors);
		}
		if (!seen.isEmpty()) {
			record(test, "FAIL", "errors: " + String.join(" | ", seen) + (failure != null ? " · " + failure : ""));
		} else if (failure != null) {
			record(test, "FAIL", failure);
		} else {
			record(test, test.check() == null ? "OK" : "PASS", "");
		}
		next();
	}

	private static LocalPlayer deadPlayer;

	private static void onDeath(LocalPlayer player) {
		if (player == deadPlayer) {
			return; // already handled; the server hasn't sent the respawn yet
		}
		deadPlayer = player;
		if (phase == Stage.Run || phase == Stage.Setup || phase == Stage.Reset) {
			Test test = tests.get(index);
			if (ctx != null) {
				ctx.held.forEach(k -> { k.setDown(false); KeyUtil.simulateHeld(k, false); });
			}
			Redline.modules().all().forEach(m -> {
				if (m.category() != Category.Client) {
					m.setEnabled(false);
				}
			});
			record(test, "FAIL", String.format("player died at y=%.1f", player.getY()));
			index++;
			phase = index >= tests.size() ? Stage.Done : Stage.Reset;
			if (phase == Stage.Done) {
				writeReport();
			}
		}
		player.respawn();
		mc().gui.setScreen(null);
		wait = 40;
	}

	private static void onDisconnect(Minecraft mc) {
		String reason = "unknown";
		if (mc.gui.screen() instanceof DisconnectedScreen screen) {
			try {
				Field field = DisconnectedScreen.class.getDeclaredField("details");
				field.setAccessible(true);
				reason = ((DisconnectionDetails) field.get(screen)).reason().getString();
			} catch (ReflectiveOperationException ignored) {
			}
		}
		if (phase == Stage.Run || phase == Stage.Setup || phase == Stage.Reset) {
			Test test = tests.get(index);
			ctx.held.forEach(k -> { k.setDown(false); KeyUtil.simulateHeld(k, false); });
			Redline.modules().all().forEach(m -> {
				if (m.category() != Category.Client) {
					m.setEnabled(false);
				}
			});
			boolean expected = test.module() == AutoDisconnect.class;
			record(test, expected ? "PASS" : "FAIL", expected ? "disconnected as designed" : "WORLD QUIT: " + reason);
			index++;
		}
		phase = index >= tests.size() ? Stage.Done : Stage.WaitWorld;
		rejoinRequested = phase != Stage.Done;
		if (phase == Stage.Done) {
			writeReport();
		}
	}

	private static void next() {
		index++;
		if (index >= tests.size()) {
			phase = Stage.Done;
			writeReport();
		} else {
			phase = Stage.Reset;
			wait = 5;
		}
	}

	private static void record(Test test, String verdict, String details) {
		String line = String.format("%-5s %-34s %s", verdict, test.name(), details);
		report.add(line);
		Redline.LOGGER.info("[DevTest] {}", line);
	}

	private static void writeReport() {
		long failed = report.stream().filter(l -> l.startsWith("FAIL")).count();
		report.add("");
		report.add(String.format("%d tests, %d failed, baseline walk %.3f b/t", report.size() - 1, failed, baselineSpeed));
		try {
			Path file = FabricLoader.getInstance().getGameDir().resolve("redline-test-report.txt");
			Files.write(file, report);
			Redline.LOGGER.info("[DevTest] done: {} failed — report at {}", failed, file);
		} catch (IOException e) {
			Redline.LOGGER.error("[DevTest] could not write report", e);
		}
		// Close the game so the gradle run ends (and nobody has to close a window that looks stuck).
		mc().execute(() -> mc().stop());
	}
}
