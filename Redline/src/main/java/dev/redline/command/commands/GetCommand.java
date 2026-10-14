package dev.redline.command.commands;

import dev.redline.command.Command;
import dev.redline.command.CommandException;
import dev.redline.module.Module;
import dev.redline.setting.Setting;
import dev.redline.ui.Text;
import dev.redline.ui.Theme;
import dev.redline.util.ChatUtil;

import java.util.ArrayList;
import java.util.List;

public final class GetCommand extends Command {
	public GetCommand() {
		super("get", "<module>", "Show a module's state and settings (hover for details)", "g");
	}

	@Override
	public void execute(String[] args) throws CommandException {
		requireArgs(args, 1);
		Module module = findModule(args[0]);

		ChatUtil.send(Text.line()
			.append(Text.of(Theme.icon(module.category()) + " ", Theme.color(module.category())))
			.append(Text.bold(module.name() + " ", Theme.TEXT))
			.append(module.isEnabled() ? Text.bold("on", Theme.ON) : Text.bold("off", Theme.OFF))
			.append(Text.of("  " + ListCommand.styleLabel(module), Theme.style(module.style())))
			.append(Text.of("  " + module.description(), Theme.TEXT_DIM)));

		// Only settings that apply to the current style/mode.
		List<Setting<?>> settings = new ArrayList<>();
		for (Setting<?> setting : module.settings()) {
			if (setting.isVisible()) {
				settings.add(setting);
			}
		}
		settings.add(module.bind());

		// Monospaced font: pad columns so names, values and hints line up.
		int nameWidth = settings.stream().mapToInt(s -> s.name().length()).max().orElse(0) + 2;
		int valueWidth = settings.stream().mapToInt(s -> s.display().length()).max().orElse(0) + 3;

		for (Setting<?> setting : settings) {
			var tooltip = Text.line()
				.append(Text.bold(setting.name(), Theme.TEXT))
				.append(Text.of("\n" + setting.description(), Theme.TEXT_DIM))
				.append(Text.of("\n" + setting.typeHint(), Theme.TEXT_FAINT));

			ChatUtil.raw(Text.hover(Text.line()
				.append(Text.mono("    " + Text.pad(setting.name(), nameWidth), Theme.TEXT_DIM))
				.append(Text.mono(Text.pad(setting.display(), valueWidth), Theme.TEXT))
				.append(Text.of(setting.typeHint(), Theme.TEXT_FAINT)), tooltip));
		}
	}
}
