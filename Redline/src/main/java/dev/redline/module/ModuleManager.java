package dev.redline.module;

import dev.redline.Redline;
import dev.redline.event.Listener;
import dev.redline.event.Priority;
import dev.redline.event.events.KeyInputEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import dev.redline.module.client.HudModule;
import dev.redline.module.client.MenuModule;
import dev.redline.module.client.Rotations;
import dev.redline.ui.Notifications;
import dev.redline.module.combat.AimBot;
import dev.redline.module.combat.AnchorAura;
import dev.redline.module.combat.AntiBot;
import dev.redline.module.combat.AntiVoid;
import dev.redline.module.combat.AutoArmor;
import dev.redline.module.combat.AutoClicker;
import dev.redline.module.combat.AutoDrain;
import dev.redline.module.combat.Backtrack;
import dev.redline.module.combat.LookHit;
import dev.redline.module.combat.PearlFollow;
import dev.redline.module.combat.WindChargeAura;
import dev.redline.module.combat.AutoDisconnect;
import dev.redline.module.combat.AutoLunge;
import dev.redline.module.combat.AutoMace;
import dev.redline.module.combat.BreachSwap;
import dev.redline.module.combat.AutoPot;
import dev.redline.module.combat.AutoSoup;
import dev.redline.module.combat.AutoStun;
import dev.redline.module.combat.AutoTotem;
import dev.redline.module.combat.AutoTrap;
import dev.redline.module.combat.AutoWeb;
import dev.redline.module.combat.AutoXP;
import dev.redline.module.combat.BedAura;
import dev.redline.module.combat.BowAimbot;
import dev.redline.module.combat.Criticals;
import dev.redline.module.combat.CrystalAura;
import dev.redline.module.combat.ElytraFly;
import dev.redline.module.combat.HoleFill;
import dev.redline.module.combat.KillAura;
import dev.redline.module.combat.MaceSmash;
import dev.redline.module.combat.ManXP;
import dev.redline.module.combat.MultiAura;
import dev.redline.module.combat.PearlCatcher;
import dev.redline.module.combat.PearlMacro;
import dev.redline.module.combat.Reach;
import dev.redline.module.combat.Surround;
import dev.redline.module.combat.TNTAura;
import dev.redline.module.combat.TPAura;
import dev.redline.module.combat.TriggerBot;
import dev.redline.module.combat.Velocity;
import dev.redline.module.combat.WindJump;
import dev.redline.module.movement.AntiAFK;
import dev.redline.module.movement.SafeWalk;
import dev.redline.module.movement.Sneak;
import dev.redline.module.movement.AutoWalk;
import dev.redline.module.movement.Parkour;
import dev.redline.module.movement.Spider;
import dev.redline.module.movement.FastLadder;
import dev.redline.module.movement.HighJump;
import dev.redline.module.movement.LongJump;
import dev.redline.module.movement.Strafe;
import dev.redline.module.movement.AntiLevitation;
import dev.redline.module.movement.InvMove;
import dev.redline.module.movement.Fly;
import dev.redline.module.movement.Glide;
import dev.redline.module.movement.NoSlow;
import dev.redline.module.movement.Phase;
import dev.redline.module.packet.Blink;
import dev.redline.module.render.AntiVanish;
import dev.redline.module.render.Breadcrumbs;
import dev.redline.module.render.ESP;
import dev.redline.module.render.Fullbright;
import dev.redline.module.render.NameTags;
import dev.redline.module.render.NoHurtCam;
import dev.redline.module.render.Tracers;
import dev.redline.module.render.Trajectories;
import dev.redline.module.packet.ClientBrand;
import dev.redline.module.packet.PingSpoof;
import dev.redline.module.packet.PacketLogger;
import dev.redline.module.packet.Timer;
import dev.redline.module.world.FastBreak;
import dev.redline.module.world.FastPlace;
import dev.redline.module.world.InvManager;
import dev.redline.module.world.Nuker;
import dev.redline.module.world.Scaffold;
import dev.redline.module.movement.Jesus;
import dev.redline.module.movement.NoFall;
import dev.redline.module.movement.Speed;
import dev.redline.module.movement.Sprint;
import dev.redline.module.movement.Step;
import dev.redline.util.ChatUtil;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class ModuleManager {
	private final List<Module> modules = new ArrayList<>();
	private final Map<String, Module> byName = new HashMap<>();
	private final Map<Class<? extends Module>, Module> byClass = new HashMap<>();

	/** The single place where modules are listed. Add new modules here. */
	public void registerAll() {
		// Movement
		register(new Fly());
		register(new Speed());
		register(new Step());
		register(new NoFall());
		register(new Jesus());
		register(new Sprint());
		register(new NoSlow());
		register(new Glide());
		register(new Phase());
		register(new AntiAFK());
		register(new SafeWalk());
		register(new Sneak());
		register(new AutoWalk());
		register(new Parkour());
		register(new Spider());
		register(new FastLadder());
		register(new HighJump());
		register(new LongJump());
		register(new Strafe());
		register(new AntiLevitation());
		register(new InvMove());

		// Combat — fighting
		register(new KillAura());
		register(new MultiAura());
		register(new TPAura());
		register(new AimBot());
		register(new TriggerBot());
		register(new LookHit());
		register(new Backtrack());
		register(new AutoClicker());
		register(new BowAimbot());
		register(new Reach());
		register(new Velocity());
		register(new Criticals());
		// Combat — mace
		register(new MaceSmash());
		register(new AutoMace());
		register(new BreachSwap());
		register(new AntiBot());
		register(new AutoStun());
		register(new AutoLunge());
		register(new AutoWeb());
		register(new AutoDrain());
		register(new PearlMacro());
		register(new PearlCatcher());
		register(new PearlFollow());
		register(new WindChargeAura());
		register(new ManXP());
		register(new AutoXP());
		register(new WindJump());
		// Combat — explosives and blocks
		register(new CrystalAura());
		register(new AnchorAura());
		register(new BedAura());
		register(new TNTAura());
		register(new Surround());
		register(new AutoTrap());
		register(new HoleFill());
		// Combat — survival
		register(new AutoTotem());
		register(new AutoArmor());
		register(new AutoPot());
		register(new AutoSoup());
		register(new AntiVoid());
		register(new ElytraFly());
		register(new AutoDisconnect());

		// Packet
		register(new PacketLogger());
		register(new Blink());
		register(new PingSpoof());
		register(new Timer());
		register(new ClientBrand());

		// World
		register(new Scaffold());
		register(new FastBreak());
		register(new FastPlace());
		register(new Nuker());
		register(new InvManager());

		// Render
		register(new Trajectories());
		register(new ESP());
		register(new Tracers());
		register(new AntiVanish());
		register(new NameTags());
		register(new Breadcrumbs());
		register(new Fullbright());
		register(new NoHurtCam());

		// Client
		register(new HudModule());
		register(new MenuModule());
		register(new Rotations());
		register(new dev.redline.module.client.LagbackAlert());
	}

	public void init() {
		registerAll();
		Redline.EVENTS.subscribe(new Listener<>(KeyInputEvent.class, this::onKey, Priority.NORMAL, "ModuleManager"));
	}

	public void register(Module module) {
		String key = module.name().toLowerCase(Locale.ROOT);
		if (byName.containsKey(key)) {
			throw new IllegalStateException("Duplicate module name: " + module.name());
		}
		module.markDefaultEnabled();
		modules.add(module);
		byName.put(key, module);
		byClass.put(module.getClass(), module);
	}

	private void onKey(KeyInputEvent event) {
		if (!event.isPress()) {
			return;
		}
		if (event.screenOpen()) {
			// Outside a world (title screen, server list...) the menu key still opens the menu, unless
			// you're typing into a text box.
			MenuModule menu = get(MenuModule.class);
			if (Minecraft.getInstance().level == null && !menu.isEnabled() && menu.bind().matches(event.key())
				&& !(Minecraft.getInstance().gui.screen().getFocused() instanceof EditBox)) {
				menu.setEnabled(true);
			}
			return;
		}

		boolean changed = false;
		for (Module module : modules) {
			if (module.bind().matches(event.key())) {
				module.toggle();
				changed = true;
				if (module.category() != Category.Client) {
					HudModule hud = get(HudModule.class);
					if (hud.notifications()) {
						Notifications.toggled(module);
					}
					if (hud.toggleMessages()) {
						ChatUtil.toggled(module);
					}
				}
			}
		}
		if (changed) {
			Redline.config().save();
		}
	}

	/** Case-insensitive lookup, or {@code null}. */
	public Module get(String name) {
		return byName.get(name.toLowerCase(Locale.ROOT));
	}

	@SuppressWarnings("unchecked")
	public <T extends Module> T get(Class<T> type) {
		return (T) byClass.get(type);
	}

	public List<Module> all() {
		return Collections.unmodifiableList(modules);
	}

	public List<Module> inCategory(Category category) {
		return modules.stream().filter(m -> m.category() == category).toList();
	}
}
