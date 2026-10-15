package dev.redline.resource;

import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackCompatibility;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.repository.RepositorySource;
import net.minecraft.world.flag.FeatureFlagSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Serves Redline's {@code assets/} (fonts) as an always-on client resource pack.
 * <p>
 * Fabric Loader alone doesn't expose mod assets — that's Fabric API's resource loader. Redline doesn't
 * depend on Fabric API, so without it this source adds the pack itself; with it, it stays out of the way
 * (Fabric API already includes our assets in its mod pack).
 */
public final class RedlinePackSource implements RepositorySource {
	private static final Logger LOGGER = LoggerFactory.getLogger("Redline");
	private static final String MOD_ID = "redline";

	@Override
	public void loadPacks(Consumer<Pack> result) {
		FabricLoader loader = FabricLoader.getInstance();
		if (loader.isModLoaded("fabric-resource-loader-v0") || loader.isModLoaded("fabric-resource-loader-v1")) {
			return;
		}
		Optional<Path> root = loader.getModContainer(MOD_ID).stream()
			.map(ModContainer::getRootPaths)
			.flatMap(List::stream)
			.filter(path -> Files.isDirectory(path.resolve("assets")))
			.findFirst();
		if (root.isEmpty()) {
			LOGGER.error("Redline assets not found; fonts will not load");
			return;
		}
		PackLocationInfo location = new PackLocationInfo(MOD_ID, Component.literal("Redline"), PackSource.BUILT_IN, Optional.empty());
		Pack.Metadata metadata = new Pack.Metadata(Component.literal("Redline fonts"), PackCompatibility.COMPATIBLE, FeatureFlagSet.of(), List.of());
		// Required: always selected, can't be switched off in the resource pack screen.
		PackSelectionConfig selection = new PackSelectionConfig(true, Pack.Position.TOP, false);
		result.accept(new Pack(location, new PathPackResources.PathResourcesSupplier(root.get()), metadata, selection));
	}
}
