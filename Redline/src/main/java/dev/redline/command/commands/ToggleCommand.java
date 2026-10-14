package dev.redline.command.commands;

import dev.redline.Redline;
import dev.redline.command.Command;
import dev.redline.command.CommandException;
import dev.redline.module.Module;
import dev.redline.util.ChatUtil;

public final class ToggleCommand extends Command {
	public ToggleCommand() {
		super("toggle", "<module>", "Turns a module on or off", "t");
	}

	@Override
	public void execute(String[] args) throws CommandException {
		requireArgs(args, 1);
		Module module = findModule(args[0]);
		module.toggle();
		ChatUtil.toggled(module);
		Redline.config().save();
	}
}
