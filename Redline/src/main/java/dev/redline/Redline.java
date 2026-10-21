package dev.redline;

import dev.redline.command.CommandManager;
import dev.redline.config.ConfigManager;
import dev.redline.dev.DevCapture;
import dev.redline.dev.ModuleTest;
import dev.redline.event.EventBus;
import dev.redline.module.ModuleManager;
import dev.redline.packet.PacketCapture;
import dev.redline.rotation.RotationManager;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.MixinEnvironment;

/**
 * Client entrypoint. Holds the global managers.
 * Redline makes no network calls of its own: it only observes/alters the game's existing connection.
 */
public final class Redline implements ClientModInitializer {
	public static final String MOD_ID = "redline";
	public static final Logger LOGGER = LoggerFactory.getLogger("Redline");
	public static final EventBus EVENTS = new EventBus();

	private static ModuleManager modules;
	private static CommandManager commands;
	private static ConfigManager config;
	private static RotationManager rotations;
	private static PacketCapture packets;

	/** The anti-cheat targets (null until the config exists, very early in startup). */
	public static dev.redline.config.AntiCheats antiCheats() {
		return config == null ? null : config.antiCheats();
	}

	@Override
	public void onInitializeClient() {
		rotations = new RotationManager();
		rotations.init();
		dev.redline.util.PacketOrder.init();
		dev.redline.util.ModuleInventory.init();

		packets = new PacketCapture();
		packets.init();

		modules = new ModuleManager();
		modules.init();

		commands = new CommandManager(".");
		commands.init();

		config = new ConfigManager(FabricLoader.getInstance().getConfigDir().resolve(MOD_ID + ".json"), modules);
		config.load();

		LOGGER.info("Redline initialized with {} modules", modules.all().size());

		DevCapture.installIfRequested();
		ModuleTest.installIfRequested();
		dev.redline.dev.FlatlineProbe.installIfRequested();

		if (Boolean.getBoolean("redline.auditMixins")) {
			// Dev aid (set by `./gradlew runClient`): force-apply every mixin once the game loop starts,
			// so a broken injection target fails immediately instead of when its class first loads.
			Minecraft.getInstance().execute(() -> {
				MixinEnvironment.getCurrentEnvironment().audit();
				LOGGER.info("Mixin audit passed");
			});
		}
	}

	public static ModuleManager modules() {
		return modules;
	}

	public static CommandManager commands() {
		return commands;
	}

	public static ConfigManager config() {
		return config;
	}

	public static RotationManager rotations() {
		return rotations;
	}

	/** Recent packets, for the menu's packet viewer. */
	public static PacketCapture packets() {
		return packets;
	}
}
