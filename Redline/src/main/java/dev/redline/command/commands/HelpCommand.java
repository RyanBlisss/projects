package dev.redline.command.commands;

import dev.redline.Redline;
import dev.redline.command.Command;
import dev.redline.command.CommandException;
import dev.redline.ui.Text;
import dev.redline.ui.Theme;
import dev.redline.util.ChatUtil;

public final class HelpCommand extends Command {
	public HelpCommand() {
		super("help", "[command]", "List commands, or show one in detail", "h", "?");
	}

	@Override
	public void execute(String[] args) throws CommandException {
		String prefix = Redline.commands().prefix();
		if (args.length > 0) {
			Command command = Redline.commands().find(args[0]);
			if (command == null) {
				throw new CommandException("Unknown command '" + args[0] + "'");
			}
			ChatUtil.send(Text.line()
				.append(Text.bold(prefix + command.name(), Theme.TEXT))
				.append(Text.of(" " + command.usage(), Theme.TEXT_DIM)));
			ChatUtil.raw(Text.of("    " + command.description(), Theme.TEXT_DIM));
			if (!command.aliases().isEmpty()) {
				ChatUtil.raw(Text.of("    aliases: " + prefix + String.join(", " + prefix, command.aliases()), Theme.TEXT_FAINT));
			}
			return;
		}

		ChatUtil.send(Text.of("commands", Theme.TEXT_DIM));
		int width = Redline.commands().all().stream()
			.mapToInt(c -> (prefix + c.name() + " " + c.usage()).length()).max().orElse(0) + 2;
		for (Command command : Redline.commands().all()) {
			String signature = prefix + command.name() + " " + command.usage();
			ChatUtil.raw(Text.line()
				.append(Text.mono("    " + prefix + command.name(), Theme.TEXT))
				.append(Text.mono(Text.pad(signature, width).substring((prefix + command.name()).length()), Theme.TEXT_FAINT))
				.append(Text.of(command.description(), Theme.TEXT_DIM)));
		}
	}
}
