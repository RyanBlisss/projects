package dev.redline.dev;

import dev.redline.Redline;
import dev.redline.event.Listener;
import dev.redline.event.Priority;
import dev.redline.event.events.AttackEvent;
import dev.redline.event.events.TickEvent;
import dev.redline.mixin.MinecraftAccessor;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.module.combat.AimBot;
import dev.redline.module.combat.AutoMace;
import dev.redline.module.combat.Backtrack;
import dev.redline.module.combat.Criticals;
import dev.redline.module.combat.KillAura;
import dev.redline.module.combat.Reach;
import dev.redline.module.combat.TriggerBot;
import dev.redline.module.combat.Velocity;
import dev.redline.module.movement.NoFall;
import dev.redline.module.movement.NoSlow;
import dev.redline.module.movement.Speed;
import dev.redline.module.movement.Sprint;
import dev.redline.module.movement.Step;
import dev.redline.module.movement.Strafe;
import dev.redline.module.packet.Timer;
import dev.redline.module.world.FastBreak;
import dev.redline.module.world.Scaffold;
import dev.redline.setting.Setting;
import dev.redline.util.KeyUtil;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Runs Redline's modules against a real server running Flatline, one scenario at a time, and records when
 * each ran. Flatline logs every violation (with a millisecond timestamp) to its history database;
 * {@code scripts/flatline_report.py} matches those to the scenario windows written here.
 * <p>
 * {@code ./gradlew runClient -PflatlineProbe [-PprobeOnly=killaura,velocity]} — joins localhost:25565 as
 * {@code Symlinks} (op, offline mode), builds an arena in the sky, runs the scenarios, then quits.
 * A Baseline scenario (no modules) runs first: anything it flags is the harness, not a module.
 */
public final class FlatlineProbe {
	private static final int X = 5000, Y = 150, Z = 5000; // platform layer is Y; you stand at Y+1
	private static final int SETUP_TICKS = 40, COOL_TICKS = 60;

	private record Enable(Class<? extends Module> module, Style style, Map<String, String> settings) {
	}

	private record Scenario(String name, List<Enable> modules, List<String> setup, int ticks, List<KeyMapping> held,
	                        Consumer<Ctx> perTick) {
	}

	private static final class Ctx {
		int tick;
		/** What really happened, logged at END: a "clean" scenario that did nothing proves nothing. */
		int attacks;
		int usingTicks;
		int airTicks;
		int lagbacksAtStart = dev.redline.module.client.LagbackAlert.total();
		final Map<String, Object> data = new HashMap<>();
	}

	private enum Stage { Join, Warmup, Setup, Run, Cool, Done }

	private static final List<Scenario> scenarios = new ArrayList<>();
	private static final List<String> timeline = new ArrayList<>();
	private static Stage stage = Stage.Join;
	private static int index;
	private static int wait;
	private static Ctx ctx;
	private static long startedAt;
	/** Client modules (Rotations...) a scenario changed, and whether they were on before it. */
	private static final Map<Module, Boolean> wasEnabled = new HashMap<>();

	private FlatlineProbe() {
	}

	public static void installIfRequested() {
		if (!Boolean.getBoolean("redline.flatlineProbe")) {
			return;
		}
		Redline.config().setReadOnly(true);
		Redline.EVENTS.subscribe(new Listener<>(TickEvent.Any.class, e -> tick(), Priority.LOWEST, "FlatlineProbe"));
		Redline.EVENTS.subscribe(new Listener<>(AttackEvent.Post.class, e -> {
			if (stage == Stage.Run && ctx != null) {
				ctx.attacks++;
			}
		}, Priority.LOWEST, "FlatlineProbe"));
		// Scenario actions (clicks) at the start of the tick, before the movement packet, like vanilla input —
		// at the end they'd arrive after it, which Flatline's Post check rightly flags.
		Redline.EVENTS.subscribe(new Listener<>(TickEvent.Pre.class, e -> {
			if (stage == Stage.Run && wait > 0) {
				runTick();
			}
		}, Priority.HIGHEST, "FlatlineProbe"));
		Redline.LOGGER.info("[Probe] armed");
	}

	/** Scenarios need the game options (key bindings), which don't exist yet when mods initialize. */
	private static void defineFiltered() {
		define();
		String only = System.getProperty("redline.probeOnly", "");
		if (!only.isBlank()) {
			List<String> wanted = List.of(only.toLowerCase(Locale.ROOT).split(","));
			scenarios.removeIf(s -> !s.name().startsWith("Baseline")
				&& wanted.stream().noneMatch(w -> s.name().toLowerCase(Locale.ROOT).contains(w.trim())));
		}
		Redline.LOGGER.info("[Probe] {} scenarios", scenarios.size());
	}

	// ---- scenarios --------------------------------------------------------------

	private static Enable on(Class<? extends Module> module, Style style, String... settings) {
		Map<String, String> map = new LinkedHashMap<>();
		for (int i = 0; i + 1 < settings.length; i += 2) {
			map.put(settings[i], settings[i + 1]);
		}
		return new Enable(module, style, map);
	}

	private static void add(String name, List<Enable> modules, List<String> setup, int ticks, List<KeyMapping> held, Consumer<Ctx> perTick) {
		scenarios.add(new Scenario(name, modules, setup, ticks, held, perTick == null ? c -> { } : perTick));
	}

	/** Arena-relative exact coordinates, always with decimals: a whole number would put a summon at the block's center. */
	private static String at(double dx, double dy, double dz) {
		return (X + dx) + " " + (Y + dy) + " " + (Z + dz);
	}

	/** Arena-relative block coordinates (fill/setblock only take integers). */
	private static String block(int dx, int dy, int dz) {
		return (X + dx) + " " + (Y + dy) + " " + (Z + dz);
	}

	private static String zombieAhead(double dx, boolean ai) {
		return "summon zombie " + at(dx + 0.5, 1, 0.5) + (ai ? " {PersistenceRequired:1b}" : " {NoAI:1b,PersistenceRequired:1b}");
	}

	/** A vanilla left click every {@code every} ticks (what a player clicking at a target does). */
	private static Consumer<Ctx> clickEvery(int every) {
		return c -> {
			if (c.tick % every == 0) {
				((MinecraftAccessor) mc()).redline$startAttack();
			}
		};
	}

	private static void define() {
		var o = mc().options;
		List<KeyMapping> none = List.of();
		List<KeyMapping> walk = List.of(o.keyUp, o.keySprint);

		// Baselines: what the harness alone does (teleports, commands, a legit fight).
		add("Baseline idle", List.of(), List.of(), 100, none, null);
		add("Baseline walk", List.of(), List.of(), 100, walk, null);
		add("Baseline fight", List.of(), List.of(zombieAhead(2, false)), 160, none, clickEvery(13));
		add("Baseline knockback", List.of(), List.of("effect clear @s minecraft:resistance", zombieAhead(1.5, true)), 160, none, null);

		// Combat
		for (Style style : Style.values()) {
			add("KillAura " + style, List.of(on(KillAura.class, style)), List.of(zombieAhead(2, false)), 200, none, null);
		}
		// Walking past a zombie off to the side: the aura's silent head points away from where you walk.
		// AimSpeed 15: at the default 6°/tick a target you sprint past is gone before the head gets there.
		add("KillAura Ghost moving", List.of(on(KillAura.class, Style.Ghost, "FOV", "180", "AimSpeed", "15")),
			List.of("summon zombie " + at(5.5, 1, 2.0) + " {NoAI:1b,PersistenceRequired:1b}"), 120, walk, null);
		add("KillAura Ghost moving MoveFix off", List.of(on(KillAura.class, Style.Ghost, "FOV", "180", "AimSpeed", "15"), on(dev.redline.module.client.Rotations.class, null, "MoveFix", "false")),
			List.of("summon zombie " + at(5.5, 1, 2.0) + " {NoAI:1b,PersistenceRequired:1b}"), 120, walk, null);
		// Walking away from a zombie that chases you: the aura fights behind you, head ~180° from your keys.
		add("KillAura Ghost retreating", List.of(on(KillAura.class, Style.Ghost, "FOV", "360", "AimSpeed", "15")),
			List.of("effect clear @s minecraft:resistance", "effect give @s minecraft:resistance infinite 2 true",
				"summon husk " + at(-1.5, 1, 0.5) + " {PersistenceRequired:1b}"), 200, List.of(o.keyUp, o.keyShift), null); // husk: doesn't burn; sneaking: it keeps up
		// Fighting while jumping: held jump (bunny-hopping on the spot), and "ground, then jump again" (jump pressed for
		// a few ticks, released, pressed again) — the situation that flagged PacketOrderO / GroundSpoof / Timer.
		add("KillAura Ghost jump held", List.of(on(KillAura.class, Style.Ghost, "FOV", "360")),
			List.of("effect clear @s minecraft:resistance", zombieAhead(1.5, true)), 240, List.of(o.keyJump), null);
		add("KillAura Ghost jump taps", List.of(on(KillAura.class, Style.Ghost, "FOV", "360")),
			List.of("effect clear @s minecraft:resistance", zombieAhead(1.5, true)), 240, none, c -> {
				boolean down = c.tick % 30 < 3; // a jump every 1.5 s: lands, stands, jumps again
				mc().options.keyJump.setDown(down);
				KeyUtil.simulateHeld(mc().options.keyJump, down);
			});
		add("KillAura Ghost jump taps walking", List.of(on(KillAura.class, Style.Ghost, "FOV", "360")),
			List.of("effect clear @s minecraft:resistance", zombieAhead(1.5, true)), 240, List.of(o.keyUp), c -> {
				boolean down = c.tick % 30 < 3;
				mc().options.keyJump.setDown(down);
				KeyUtil.simulateHeld(mc().options.keyJump, down);
			});
		// The same with CritTiming WhenAirborne: the hit is held while you rise and goes out on the fall / on the ground.
		add("KillAura Ghost crit jump held", List.of(on(KillAura.class, Style.Ghost, "FOV", "360", "CritTiming", "WhenAirborne")),
			List.of("effect clear @s minecraft:resistance", zombieAhead(1.5, true)), 240, List.of(o.keyJump), null);
		add("KillAura Ghost crit jump taps", List.of(on(KillAura.class, Style.Ghost, "FOV", "360", "CritTiming", "WhenAirborne")),
			List.of("effect clear @s minecraft:resistance", zombieAhead(1.5, true)), 240, none, c -> {
				boolean down = c.tick % 30 < 3;
				mc().options.keyJump.setDown(down);
				KeyUtil.simulateHeld(mc().options.keyJump, down);
			});
		add("KillAura Ghost crit jump taps walking", List.of(on(KillAura.class, Style.Ghost, "FOV", "360", "CritTiming", "WhenAirborne")),
			List.of("effect clear @s minecraft:resistance", zombieAhead(1.5, true)), 240, List.of(o.keyUp, o.keySprint), c -> {
				boolean down = c.tick % 30 < 3;
				mc().options.keyJump.setDown(down);
				KeyUtil.simulateHeld(mc().options.keyJump, down);
			});
		add("KillAura Ghost CPS", List.of(on(KillAura.class, Style.Ghost, "Timing", "CPS", "MinCPS", "7", "MaxCPS", "11")),
			List.of(zombieAhead(2, false)), 200, none, null);
		for (Style style : Style.values()) {
			add("Velocity " + style, List.of(on(Velocity.class, style)),
				List.of("effect clear @s minecraft:resistance", zombieAhead(1.5, true)), 200, none, null);
		}
		add("Reach 3.4", List.of(on(Reach.class, null, "Entity", "3.40")), List.of(zombieAhead(3.6, false)), 160, none, clickEvery(13));
		// Assist: Lock aims every rendered frame, and the probe's window (on another workspace) barely renders.
		add("AimBot+TriggerBot", List.of(on(AimBot.class, null, "Activation", "Always", "Mode", "Assist"), on(TriggerBot.class, null),
			on(dev.redline.module.client.Rotations.class, null, "SmoothCamera", "false")),
			List.of("summon zombie " + at(2.5, 1, 1.3) + " {NoAI:1b,PersistenceRequired:1b}"), 200, none, null);
		// Blatant-only: its fake hop packets are expected to flag (this is the one that flagged Timer/GroundSpoof/Simulation).
		add("Criticals (blatant only)+KillAura", List.of(on(Criticals.class, null), on(KillAura.class, Style.Ghost)),
			List.of(zombieAhead(2, false)), 200, none, null);
		add("WTap+KillAura", List.of(on(Strafe.class, null, "AirControl", "false", "WTap", "true", "WTapPlayersOnly", "false"),
			on(KillAura.class, Style.Ghost)), List.of(zombieAhead(3, false)), 200, walk, null);
		add("Backtrack Ghost+KillAura", List.of(on(Backtrack.class, Style.Ghost, "Hostiles", "true"), on(KillAura.class, Style.Ghost)),
			List.of(zombieAhead(2.5, true)), 300, none, null);
		add("Backtrack Blatant Entity+KillAura", List.of(on(Backtrack.class, Style.Blatant, "Hostiles", "true", "Mode", "Entity"), on(KillAura.class, Style.Ghost)),
			List.of(zombieAhead(2.5, true)), 300, none, null);
		// Falling onto a zombie again and again, sword in hand: AutoMace takes the mace out (SwitchEarly), the hit
		// smashes, the sword comes back — every switch has to keep vanilla's packet order (PacketOrderE).
		// AutoTotem while walking with InvMove on (keys read through the screen): it must stop you while it works.
		add("AutoTotem walking + InvMove", List.of(on(dev.redline.module.combat.AutoTotem.class, Style.Ghost, "MinDelay", "0", "MaxDelay", "1"),
			on(dev.redline.module.movement.InvMove.class, Style.Ghost)),
			List.of("give @s stone 576", "give @s diamond_sword"), 240, List.of(o.keyUp), c -> {
				if (c.tick % 30 == 5) {
					cmd("item replace entity @s weapon.offhand with air");
					cmd("give @s totem_of_undying");
				}
			});
		// AutoTotem: a pop every 1.5 s (offhand cleared, a fresh totem handed over), for the default and the fast options.
		for (String how : List.of("default", "OneTick", "ClickWithoutOpening")) {
			List<String> settings = new ArrayList<>(List.of("MinDelay", "0", "MaxDelay", "1"));
			if (how.equals("OneTick")) {
				settings.addAll(List.of("OneTick", "true"));
			}
			if (how.equals("ClickWithoutOpening")) {
				settings.addAll(List.of("ClickWithoutOpening", "true"));
			}
			add("AutoTotem " + how, List.of(on(dev.redline.module.combat.AutoTotem.class, Style.Ghost, settings.toArray(new String[0]))),
				List.of("give @s stone 576", "give @s diamond_sword"), 240, List.of(o.keyUp), c -> {
					if (c.tick % 30 == 5) {
						cmd("item replace entity @s weapon.offhand with air");
						cmd("give @s totem_of_undying"); // lands in the hotbar or the inventory, like a restock
					}
				});
		}
		add("AutoMace swaps+KillAura", List.of(on(AutoMace.class, null), on(KillAura.class, Style.Ghost, "FOV", "360", "AimSpeed", "40")),
			List.of("give @s diamond_sword", "give @s mace", "summon zombie " + at(1.5, 1, 0.5) + " {NoAI:1b,PersistenceRequired:1b,Health:1000f,attributes:[{id:\"minecraft:max_health\",base:1000}]}"),
			240, none, c -> {
				if (c.tick % 40 == 1) {
					cmd("tp @s " + at(0.5, 7, 0.5) + " -90 60");
				}
			});
		add("WindJump SameTick", List.of(on(dev.redline.module.combat.WindJump.class, null)),
			List.of("give @s mace", "give @s wind_charge 32"), 160, List.of(o.keyJump), null);
		// Elytra on and jump spammed: WindJump throws on the ground press; presses in the air open the elytra.
		add("WindJump elytra spam", List.of(on(dev.redline.module.combat.WindJump.class, null)),
			List.of("item replace entity @s armor.chest with elytra", "give @s mace", "give @s wind_charge 32"), 200, none, c -> {
				boolean down = c.tick % 6 < 3; // press 3 ticks, release 3 ticks
				mc().options.keyJump.setDown(down);
				KeyUtil.simulateHeld(mc().options.keyJump, down);
			});
		add("WindJump walking", List.of(on(dev.redline.module.combat.WindJump.class, null)),
			List.of("give @s mace", "give @s wind_charge 32"), 120, List.of(o.keyJump, o.keyUp), null);
		add("WindJump sprinting", List.of(on(dev.redline.module.combat.WindJump.class, null)),
			List.of("give @s mace", "give @s wind_charge 32"), 120, List.of(o.keyJump, o.keyUp, o.keySprint), null);
		// Your own pearl throws mid-fight: KillAura's head is on the zombie; ThrowTurn turns it to your view first.
		add("KillAura+pearl throws", List.of(on(KillAura.class, Style.Ghost, "FOV", "360")),
			List.of("give @s ender_pearl 16", zombieAhead(2, false)), 200, none, c -> {
				if (c.tick == 2) {
					cmd("tp @s " + at(0.5, 1, 0.5) + " 180 -30"); // looking away from the zombie
				}
				if (c.tick % 40 == 10) {
					((MinecraftAccessor) mc()).redline$startUseItem();
				}
			});
		// AutoMace ElytraSwap on a real dive: chestplate on, smash, elytra back (right-clicks while aiming).
		add("AutoMace ElytraSwap", List.of(on(AutoMace.class, null, "ElytraSwap", "true", "Reglide", "false", "SwapAhead", "10")),
			List.of("item replace entity @s armor.chest with elytra", "give @s mace", "give @s diamond_chestplate",
				"summon husk " + at(3.0, 1, 0.5) + " {NoAI:1b,PersistenceRequired:1b}"), 80, none, c -> {
				if (c.tick == 1) {
					cmd("tp @s " + at(0.5, 16, 0.5) + " -90 65");
				}
				if (c.tick == 4 && mc().player.tryToStartFallFlying()) {
					mc().getConnection().send(new net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket(mc().player,
						net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
				}
			});
		// Many UpOnly throws (the BadPacketsJ flag is intermittent): standing, walking, gliding.
		for (String how : List.of("standing", "walking", "gliding")) {
			List<String> kit = new ArrayList<>(List.of("give @s ender_pearl 16", "give @s wind_charge 64"));
			if (how.equals("gliding")) {
				kit.add("item replace entity @s armor.chest with elytra");
			}
			add("UpOnly many " + how, List.of(on(dev.redline.module.combat.PearlCatcher.class, Style.Ghost, "UpOnly", "true")), kit, 600,
				how.equals("walking") ? List.of(o.keyUp) : none, c -> {
					if (how.equals("gliding") && c.tick % 60 == 1) {
						cmd("tp @s " + at(0.5, 30, 0.5) + " -90 20");
					}
					if (how.equals("gliding") && c.tick % 60 == 4 && mc().player.tryToStartFallFlying()) {
						mc().getConnection().send(new net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket(mc().player,
							net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
					}
					if (c.tick % 60 == 8) {
						((MinecraftAccessor) mc()).redline$startUseItem();
					}
				});
		}
		add("PearlCatcher UpOnly Ghost", List.of(on(dev.redline.module.combat.PearlCatcher.class, Style.Ghost, "UpOnly", "true")),
			List.of("give @s ender_pearl 8", "give @s wind_charge 32"), 200, none, c -> {
				if (c.tick % 60 == 5) {
					((MinecraftAccessor) mc()).redline$startUseItem(); // a pearl throw, looking straight ahead
				}
			});
		add("AutoMace KillHit", List.of(on(AutoMace.class, null, "KillHit", "true")),
			List.of("give @s diamond_sword", "give @s mace", "summon zombie " + at(2.5, 1, 0.5) + " {NoAI:1b,PersistenceRequired:1b,Health:4f}"),
			100, none, null);

		// Movement
		for (Style style : Style.values()) {
			add("Speed " + style, List.of(on(Speed.class, style)), List.of(), 120, walk, null);
		}
		add("Sprint", List.of(on(Sprint.class, null)), List.of(), 100, List.of(o.keyUp), null);
		add("Step", List.of(on(Step.class, null)), List.of("fill " + block(3, 1, -2) + " " + block(3, 1, 2) + " stone"), 80, walk, null);
		add("NoFall", List.of(on(NoFall.class, null)), List.of("tp @s " + at(0.5, 12, 0.5)), 80, none, null);
		add("NoSlow (blatant only)", List.of(on(NoSlow.class, null)), List.of("give @s golden_apple 16", "effect clear @s minecraft:saturation"),
			120, List.of(o.keyUp, o.keySprint, o.keyUse), c -> {
				if (!mc().player.isUsingItem() && c.tick % 5 == 0) {
					((MinecraftAccessor) mc()).redline$startUseItem(); // a right click; holding then keeps eating
				}
			});
		add("Timer 1.10", List.of(on(Timer.class, null, "Speed", "1.10")), List.of(), 120, walk, null);
		for (Style style : Style.values()) {
			add("Scaffold " + style, List.of(on(Scaffold.class, style)),
				List.of("give @s stone 64", "fill " + block(1, 0, -1) + " " + block(12, 0, 1) + " air"), 120, List.of(o.keyUp), null);
		}
		for (Style style : Style.values()) {
			add("FastBreak " + style, List.of(on(FastBreak.class, style)),
				List.of("give @s diamond_pickaxe", "fill " + block(1, 1, 0) + " " + block(1, 2, 0) + " dirt"), 120, List.of(o.keyAttack), null);
		}
	}

	// ---- running ------------------------------------------------------------------

	private static Minecraft mc() {
		return Minecraft.getInstance();
	}

	private static void cmd(String command) {
		if (mc().getConnection() != null) {
			mc().getConnection().sendCommand(command);
		}
	}

	private static void tick() {
		Minecraft mc = mc();
		if (stage == Stage.Done) {
			return;
		}
		LocalPlayer player = mc.player;
		if (player == null || mc.level == null) {
			if (stage != Stage.Join) {
				Redline.LOGGER.warn("[Probe] lost the connection in {} — stopping", stage);
				finish();
			}
			return;
		}
		if (player.isDeadOrDying()) {
			player.respawn();
			return;
		}
		if (wait > 0) {
			wait--;
			return;
		}
		switch (stage) {
			case Join -> {
				defineFiltered();
				// First time in: go to the arena and let its chunks load.
				cmd("gamemode survival");
				cmd("time set day");
				cmd("tp @s " + at(0.5, 1, 0.5) + " -90 0");
				stage = Stage.Warmup;
				wait = 80;
			}
			case Warmup -> {
				startedAt = System.currentTimeMillis();
				if (scenarios.isEmpty()) {
					finish();
					return;
				}
				setup();
			}
			case Setup -> {
				try {
					begin();
				} catch (RuntimeException e) {
					Redline.LOGGER.error("[Probe] {} could not start, skipping: {}", scenarios.get(index).name(), e.toString());
					timeline.add(scenarios.get(index).name() + " (SKIPPED: " + e.getMessage() + ")");
					stage = Stage.Cool;
					wait = 1;
				}
			}
			case Run -> end();
			case Cool -> {
				index++;
				if (index >= scenarios.size()) {
					finish();
				} else {
					setup();
				}
			}
			default -> {
			}
		}
	}

	private static void setup() {
		Scenario s = scenarios.get(index);
		for (Module module : Redline.modules().all()) {
			if (module.category() != Category.Client) {
				module.setEnabled(false);
			}
		}
		cmd("kill @e[type=!player,x=" + X + ",y=" + Y + ",z=" + Z + ",distance=..40]");
		// Long along +X (you face and walk that way), so walking scenarios stay on it.
		cmd("fill " + block(-12, 0, -12) + " " + block(48, 0, 12) + " stone");
		cmd("fill " + block(-12, 1, -12) + " " + block(48, 8, 12) + " air");
		cmd("clear @s");
		if (mc().player.getInventory().getSelectedSlot() != 0) {
			dev.redline.util.InventoryUtil.selectSlot(0); // a scenario may have left another slot selected
		}
		cmd("effect clear @s");
		cmd("effect give @s minecraft:instant_health 1 10 true");
		cmd("effect give @s minecraft:saturation 1 10 true");
		cmd("effect give @s minecraft:resistance infinite 4 true");
		cmd("tp @s " + at(0.5, 1, 0.5) + " -90 0");
		s.setup().forEach(FlatlineProbe::cmd);
		ctx = new Ctx();
		stage = Stage.Setup;
		wait = SETUP_TICKS;
	}

	private static void begin() {
		Scenario s = scenarios.get(index);
		for (Enable enable : s.modules()) {
			Module module = Redline.modules().get(enable.module());
			wasEnabled.putIfAbsent(module, module.isEnabled());
			module.settings().forEach(Setting::reset);
			if (enable.style() != null) {
				module.getSetting("Style").parse(enable.style().name());
			}
			enable.settings().forEach((name, value) -> {
				Setting<?> setting = module.getSetting(name);
				if (setting == null) {
					throw new IllegalArgumentException(module.name() + " has no setting " + name);
				}
				setting.parse(value);
			});
			module.setEnabled(true);
		}
		s.held().forEach(k -> {
			k.setDown(true);
			KeyUtil.simulateHeld(k, true);
		});
		ctx.lagbacksAtStart = dev.redline.module.client.LagbackAlert.total(); // from here: not the setup teleport
		timeline.add(s.name() + "\t" + System.currentTimeMillis());
		Redline.LOGGER.info("[Probe] BEGIN {}", s.name());
		stage = Stage.Run;
		wait = s.ticks();
	}

	private static void runTick() {
		Scenario s = scenarios.get(index);
		ctx.tick++;
		// Keys a module let go of (W-tap, jump reset) come back next tick, like a player still holding them.
		s.held().forEach(k -> {
			// (Not behind an open screen: vanilla doesn't re-read held keys there — only InvMove does.)
			if (!k.isDown() && KeyUtil.physicallyDown(k) && ctx.tick % 3 == 0 && mc().gui.screen() == null) {
				k.setDown(true);
			}
		});
		LocalPlayer player = mc().player;
		if (player.isUsingItem()) {
			ctx.usingTicks++;
		}
		if (!player.onGround()) {
			ctx.airTicks++;
		}
		if (Boolean.getBoolean("redline.probeDebug") && ctx.tick % 2 == 0) {
			var zombie = mc().level.getEntitiesOfClass(net.minecraft.world.entity.monster.zombie.Zombie.class, player.getBoundingBox().inflate(12))
				.stream().findFirst().orElse(null);
			Redline.LOGGER.info("[Probe] t{} pos {} {} cam {} head {} keys {} sprint {} zombie {}", ctx.tick,
				String.format("%.2f", player.getX() - X), String.format("%.2f", player.getZ() - Z), String.format("%.0f", player.getYRot()),
				String.format("%.0f", Redline.rotations().serverRotation().yaw()), player.input.keyPresses, player.isSprinting(),
				zombie == null ? "none" : String.format("%.2f", Math.sqrt(zombie.getBoundingBox().distanceToSqr(player.getEyePosition())))
					+ (zombie == null ? "" : " alive=" + zombie.isAlive() + " hp=" + zombie.getHealth() + " los=" + player.hasLineOfSight(zombie)
						+ " zpos=" + String.format("%.2f %.2f %.2f", zombie.getX() - X, zombie.getY() - Y, zombie.getZ() - Z)
						+ " ppos.y=" + String.format("%.2f", player.getY() - Y)));
			StringBuilder modules = new StringBuilder();
			for (Enable enable : s.modules()) {
				Module m = Redline.modules().get(enable.module());
				modules.append(m.name()).append(m.isEnabled() ? "+" : "-").append(m.isSuspended() ? "(susp)" : "").append(' ');
			}
			KillAura aura = Redline.modules().get(KillAura.class);
			Redline.LOGGER.info("[Probe]   screen={} modules={} auraTarget={}", mc().gui.screen() == null ? "none" : mc().gui.screen().getClass().getSimpleName(), modules,
				aura.isEnabled() && aura.target() != null ? aura.target().getType().toShortString() : "none");
			if (aura.isEnabled() && zombie != null) {
				var view = new dev.redline.rotation.Rotation(player.getYRot(), player.getXRot());
				Redline.LOGGER.info("[Probe]   aura FOV={} Range={} Style={} Hostiles={} angle={} enemy={} allied={}",
					aura.getSetting("FOV").display(), aura.getSetting("Range").display(), aura.style(), aura.getSetting("Hostiles").display(),
					String.format("%.0f", dev.redline.rotation.RotationUtil.angle(view, dev.redline.rotation.RotationUtil.toward(player.getEyePosition(), zombie.getBoundingBox().getCenter()))),
					zombie instanceof net.minecraft.world.entity.monster.Enemy, player.isAlliedTo(zombie));
			}
		}
		try {
			s.perTick().accept(ctx);
		} catch (RuntimeException e) {
			Redline.LOGGER.warn("[Probe] {} tick failed", s.name(), e);
		}
	}

	private static void end() {
		Scenario s = scenarios.get(index);
		int last = timeline.size() - 1;
		timeline.set(last, timeline.get(last) + "\t" + System.currentTimeMillis());
		s.held().forEach(k -> {
			k.setDown(false);
			KeyUtil.simulateHeld(k, false);
		});
		for (Enable enable : s.modules()) {
			Module module = Redline.modules().get(enable.module());
			module.setEnabled(false);
			module.settings().forEach(Setting::reset);
		}
		// Client modules go back to how they were (they aren't turned off between scenarios).
		wasEnabled.forEach((module, on) -> {
			if (module.category() == Category.Client) {
				module.setEnabled(on);
			}
		});
		wasEnabled.clear();
		Redline.LOGGER.info("[Probe] END {} — {} hits sent, {} ticks using an item, {} ticks airborne, {} lagbacks", s.name(), ctx.attacks, ctx.usingTicks,
			ctx.airTicks, dev.redline.module.client.LagbackAlert.total() - ctx.lagbacksAtStart);
		stage = Stage.Cool;
		wait = COOL_TICKS; // late flags (buffers, transactions) still land in this scenario's tail
	}

	private static void finish() {
		stage = Stage.Done;
		Path dir = FabricLoader.getInstance().getGameDir().resolve("flatline-probe");
		try {
			Files.createDirectories(dir);
			List<String> lines = new ArrayList<>();
			lines.add("# scenario\tbegin_ms\tend_ms (probe started " + startedAt + ")");
			lines.addAll(timeline);
			Files.write(dir.resolve("timeline.tsv"), lines);
			Redline.LOGGER.info("[Probe] done: {} scenarios, timeline at {}", timeline.size(), dir.resolve("timeline.tsv"));
		} catch (IOException e) {
			Redline.LOGGER.error("[Probe] could not write the timeline", e);
		}
		Minecraft mc = mc();
		mc.execute(() -> {
			if (mc.level != null) {
				mc.level.disconnect(Component.literal("Probe finished"));
			}
			mc.stop();
		});
	}
}
