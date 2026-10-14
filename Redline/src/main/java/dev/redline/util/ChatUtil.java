package dev.redline.util;

import dev.redline.module.Module;
import dev.redline.ui.Text;
import dev.redline.ui.Theme;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** Client-side chat output in Redline's style. Nothing here is ever sent to the server. */
public final class ChatUtil {
	private ChatUtil() {
	}

	public static void info(String message) {
		send(Text.of(message, Theme.TEXT_DIM));
	}

	public static void error(String message) {
		send(Text.of(message, Theme.OFF));
	}

	/** {@code Speed.Multiplier = 1.40} */
	public static void value(String owner, String name, String value) {
		send(Text.line()
			.append(Text.of(owner, Theme.TEXT))
			.append(Text.of("." + name, Theme.TEXT_DIM))
			.append(Text.of(" = ", Theme.TEXT_FAINT))
			.append(Text.bold(value, Theme.TEXT)));
	}

	/** Module name in its style color (ghost / blatant). */
	public static MutableComponent moduleName(Module module, boolean bold) {
		int color = module.isEnabled() ? Theme.style(module.style()) : Theme.styleDim(module.style());
		return bold ? Text.bold(module.name(), color) : Text.of(module.name(), color);
	}

	public static void toggled(Module module) {
		send(Text.line()
			.append(Text.of(Theme.icon(module.category()) + " ", Theme.color(module.category())))
			.append(Text.bold(module.name() + " ", Theme.style(module.style())))
			.append(module.isEnabled() ? Text.bold("on", Theme.ON) : Text.bold("off", Theme.OFF)));
	}

	/** Sends {@code redline › <message>} to the local chat. Safe to call from any thread. */
	public static void send(Component message) {
		MutableComponent line = Text.line()
			.append(Text.bold("redline", Theme.ACCENT))
			.append(Text.of(" › ", Theme.TEXT_FAINT))
			.append(message);
		raw(line);
	}

	/** Sends a line without the prefix (for continuation lines like in {@code .get}). */
	public static void raw(Component message) {
		Minecraft mc = Minecraft.getInstance();
		mc.execute(() -> mc.gui.hud.getChat().addClientSystemMessage(message));
	}
}
