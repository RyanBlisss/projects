package dev.redline.dev;

import dev.redline.Redline;
import dev.redline.event.Listener;
import dev.redline.event.Priority;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.module.combat.*;
import dev.redline.module.movement.*;
import dev.redline.module.packet.Blink;
import dev.redline.module.packet.PacketLogger;
import dev.redline.module.packet.PingSpoof;
import dev.redline.module.packet.Timer;
import dev.redline.module.world.FastBreak;
import dev.redline.module.world.FastPlace;
import dev.redline.module.world.Nuker;
import dev.redline.module.world.Scaffold;
import dev.redline.setting.Setting;
import dev.redline.util.InventoryUtil;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.DisconnectionDetails;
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
		smoke(NoSlow.class, Style.Ghost, forward);
		smoke(NoSlow.class, Style.Blatant, forward);
		add("Phase Clip", Phase.class, null, 40, c -> { cmd("fill " + (X + 2) + " " + (Y + 1) + " " + (Z - 1) + " " + (X + 2) + " " + (Y + 2) + " " + (Z + 1) + " stone"); forward.accept(c); }, null, null);
		add("Phase NoClip", Phase.class, null, 40, c -> { set(module(Phase.class), "Mode", "NoClip"); forward.accept(c); }, null, null);
		add("AntiAFK", AntiAFK.class, null, 140, c -> set(module(AntiAFK.class), "Interval", "5"), null, null);

		// Combat — hitting a zombie
		for (Style style : Style.values()) {
			add("KillAura " + style, KillAura.class, style, 80, zombieAhead, null, ModuleTest::zombieHurt);
			add("MultiAura " + style, MultiAura.class, style, 80, zombieAhead, null, ModuleTest::zombieHurt);
		}
		add("TriggerBot", TriggerBot.class, null, 60, zombieAhead, null, ModuleTest::zombieHurt);
		add("AutoClicker", AutoClicker.class, null, 60, c -> { zombieAhead.accept(c); hold(c, mc().options.keyAttack); }, null, ModuleTest::zombieHurt);
		add("AimBot", AimBot.class, null, 40, c -> { zombieAhead.accept(c); hold(c, mc().options.keyAttack); }, null, null);
		add("TPAura", TPAura.class, null, 60, c -> summonZombie(10, true), null, ModuleTest::zombieHurt);
		add("BowAimbot", BowAimbot.class, null, 60, c -> { give("bow"); give("arrow 16"); zombieAhead.accept(c); hold(c, mc().options.keyUse); }, null, null);
		add("Reach", Reach.class, null, 40, zombieAhead, null, null);
		for (Style style : Style.values()) {
			add("Velocity " + style, Velocity.class, style, 100, c -> summonZombie(2, false), null, null);
		}
		for (String mode : List.of("Packet", "Jump")) {
			add("Criticals " + mode + " + KillAura", Criticals.class, null, 100, c -> {
				set(module(Criticals.class), "Mode", mode);
				companion(c, KillAura.class, "Style", "Blatant");
				zombieAhead.accept(c);
			}, null, ModuleTest::zombieHurt);
		}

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
		smoke(CrystalAura.class, Style.Ghost, c -> give("end_crystal 16"));
		add("AnchorAura Blatant", AnchorAura.class, Style.Blatant, 80, c -> {
			set(module(AnchorAura.class), "Hostiles", "true");
			give("respawn_anchor 4");
			give("glowstone 16");
			c.data.put("count", 4);
			summonZombie(3, true);
		}, null, c -> countDropped(c, Items.RESPAWN_ANCHOR));
		smoke(BedAura.class, Style.Blatant, c -> { set(module(BedAura.class), "Hostiles", "true"); give("red_bed 4"); summonZombie(3, true); });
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
			add("AutoPot " + style, AutoPot.class, style, 60, c -> {
				vulnerable();
				give("splash_potion[potion_contents={potion:\"minecraft:healing\"}] 3");
				c.data.put("count", 3);
			}, c -> {
				if (c.tick == 1) {
					cmd("damage @p 12 minecraft:generic"); // items are in the hotbar by now
				}
			}, c -> countDropped(c, Items.SPLASH_POTION));
			add("AutoSoup " + style, AutoSoup.class, style, 60, c -> {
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
			}, c -> countDropped(c, Items.MUSHROOM_STEW));
			smoke(AntiVoid.class, style, forward);
		}
		add("AutoArmor Blatant", AutoArmor.class, Style.Blatant, 40, c -> give("diamond_chestplate"), null,
			c -> !mc().player.getItemBySlot(EquipmentSlot.CHEST).isEmpty() ? null : "chestplate not equipped");
		smoke(AutoArmor.class, Style.Ghost, c -> give("diamond_chestplate"));
		smoke(ElytraFly.class, null, forward);

		// Packet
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
		add("Scaffold Blatant", Scaffold.class, Style.Blatant, 60, c -> {
			give("cobblestone 64");
			cmd("fill " + (X + 1) + " " + Y + " " + (Z - 1) + " " + (X + 10) + " " + Y + " " + (Z + 1) + " air");
			forward.accept(c);
		}, null, c -> mc().player.getY() >= Y + 0.5 ? null : "fell off (y " + String.format("%.1f", mc().player.getY()) + ")");
		smoke(Scaffold.class, Style.Ghost, c -> give("cobblestone 64"));
		smoke(FastBreak.class, Style.Ghost, null);
		smoke(FastBreak.class, Style.Blatant, null);
		smoke(FastPlace.class, null, null);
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
		if (awaitingServer) {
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
		for (Module module : Redline.modules().all()) {
			if (module.category() != Category.Client) {
				module.setEnabled(false);
			}
		}
		cmd("kill @e[type=!player,x=" + X + ",y=" + Y + ",z=" + Z + ",distance=..60]");
		buildPlatform();
		cmd("clear @p");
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
		ctx.held.forEach(k -> k.setDown(true));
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
		ctx.companions.forEach(m -> m.setEnabled(false));
		if (test.module() != null) {
			module(test.module()).setEnabled(false);
		}
		record(test, "FAIL", failure);
		next();
	}

	private static void finishTest(Test test, String failure) {
		ctx.held.forEach(k -> k.setDown(false));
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
				ctx.held.forEach(k -> k.setDown(false));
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
			ctx.held.forEach(k -> k.setDown(false));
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
	}
}
