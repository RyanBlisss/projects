package dev.redline.event.events;

/** The client brand about to be sent to a server when joining ({@code minecraft:brand}). */
public final class ClientBrandEvent {
	private String brand;

	public ClientBrandEvent(String brand) {
		this.brand = brand;
	}

	public String brand() {
		return brand;
	}

	public void setBrand(String brand) {
		this.brand = brand;
	}
}
