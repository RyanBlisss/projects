package dev.redline.command.commands;

import dev.redline.Redline;
import dev.redline.command.Command;
import dev.redline.command.CommandException;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.ui.Text;
import dev.redline.ui.Theme;
import dev.redline.util.ChatUtil;
import net.minecraft.network.chat.MutableComponent;

import java.util.List;

public final class ListCommand extends Command {
	public ListCommand() {
		super("list", "[category]", "List modules (bright = on, hover for details)", "l", "modules");
	}

	@Override
	public void execute(String[] args) throws CommandException {
		Category only = null;
		if (args.length > 0) {
			for (Category category : Category.values()) {
				if (category.name().equalsIgnoreCase(args[0])) {
					only = category;
				}
			}
			if (only == null) {
				throw new CommandException("Unknown category '" + args[0] + "'");
			}
		}

		int labelWidth = 0;
		for (Category category : Category.values()) {
			labelWidth = Math.max(labelWidth, category.name().length());
		}

		for (Category category : Category.values()) {
			List<Module> modules = Redline.modules().inCategory(category);
			if ((only != null && category != only) || modules.isEmpty()) {
				continue;
			}

			int color = Theme.color(category);
			MutableComponent line = Text.line()
				.append(Text.of(Theme.icon(category) + " ", color))
				.append(Text.mono(Text.pad(category.name(), labelWidth + 2), color));

			for (int i = 0; i < modules.size(); i++) {
				Module module = modules.get(i);
				var tooltip = Text.line()
					.append(Text.bold(module.name(), Theme.TEXT))
					.append(Text.of(module.isEnabled() ? "  on" : "  off", module.isEnabled() ? Theme.ON : Theme.OFF))
					.append(Text.of("  " + styleLabel(module), Theme.style(module.style())))
					.append(Text.of("\n" + module.description(), Theme.TEXT_DIM));
				line.append(Text.hover(ChatUtil.moduleName(module, module.isEnabled()), tooltip));
				if (i < modules.size() - 1) {
					line.append(Text.of(" · ", Theme.TEXT_FAINT));
				}
			}
			ChatUtil.send(line);
		}
		ChatUtil.raw(Text.line()
			.append(Text.of("    ghost", Theme.GHOST))
			.append(Text.of(" · ", Theme.TEXT_FAINT))
			.append(Text.of("blatant", Theme.BLATANT))
			.append(Text.of("   dim = off", Theme.TEXT_FAINT)));
	}

	static String styleLabel(Module module) {
		String label = module.style().name().toLowerCase(java.util.Locale.ROOT);
		return module.isDualStyle() ? label + " (switchable)" : label;
	}
}
