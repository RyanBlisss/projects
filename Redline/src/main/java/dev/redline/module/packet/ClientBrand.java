package dev.redline.module.packet;

import dev.redline.event.events.ClientBrandEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.StringSetting;

/**
 * Chooses the client brand the server sees ({@code minecraft:brand}, sent once when joining — rejoin
 * after changing it). Fabric reports "fabric"; anti-cheats and plugins often branch on this.
 */
public final class ClientBrand extends Module {
	private final StringSetting brand = text("Brand", "Brand sent to the server on join, e.g. vanilla, fabric, lunarclient", "vanilla");

	public ClientBrand() {
		super("ClientBrand", "Spoofs the client brand sent to servers", Category.Packet, Style.Ghost);
		on(ClientBrandEvent.class, e -> {
			if (!brand.get().isBlank()) {
				e.setBrand(brand.get().trim());
			}
		});
	}

	@Override
	public String hudInfo() {
		return brand.get();
	}
}
