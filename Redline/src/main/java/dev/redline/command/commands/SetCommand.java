package dev.redline.command.commands;

import dev.redline.Redline;
import dev.redline.command.Command;
import dev.redline.command.CommandException;
import dev.redline.module.Module;
import dev.redline.setting.Setting;
import dev.redline.util.ChatUtil;

import java.util.Arrays;

public final class SetCommand extends Command {
	public SetCommand() {
		super("set", "<module> <setting> <value>", "Change a setting; numbers accept ++ / -- for one step", "s");
	}

	@Override
	public void execute(String[] args) throws CommandException {
		requireArgs(args, 2);
		Module module = findModule(args[0]);
		Setting<?> setting = args[1].equalsIgnoreCase("bind") ? module.bind() : module.getSetting(args[1]);
		if (setting == null) {
			throw new CommandException(module.name() + " has no setting '" + args[1] + "' — see "
				+ Redline.commands().prefix() + "get " + module.name());
		}

		if (args.length == 2) {
			ChatUtil.value(module.name(), setting.name(), setting.display() + "   " + setting.typeHint());
			return;
		}

		String value = String.join(" ", Arrays.copyOfRange(args, 2, args.length));
		try {
			setting.parse(value);
		} catch (IllegalArgumentException e) {
			throw new CommandException(module.name() + "." + setting.name() + ": " + e.getMessage());
		}

		ChatUtil.value(module.name(), setting.name(), setting.display());
		Redline.config().save();
	}
}
