package dev.redline.command.commands;

import dev.redline.Redline;
import dev.redline.command.Command;
import dev.redline.command.CommandException;
import dev.redline.module.Module;
import dev.redline.util.ChatUtil;

public final class BindCommand extends Command {
	public BindCommand() {
		super("bind", "<module> <key|none>", "Binds a key that toggles the module (e.g. g, f6, right.shift)", "b");
	}

	@Override
	public void execute(String[] args) throws CommandException {
		requireArgs(args, 2);
		Module module = findModule(args[0]);
		try {
			module.bind().parse(args[1]);
		} catch (IllegalArgumentException e) {
			throw new CommandException(e.getMessage());
		}

		ChatUtil.info(module.bind().isBound()
			? module.name() + " bound to " + module.bind().display()
			: module.name() + " unbound");
		Redline.config().save();
	}
}
