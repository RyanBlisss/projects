package dev.redline.command.commands;

import dev.redline.command.Command;
import dev.redline.command.CommandException;
import dev.redline.config.Presets;
import dev.redline.util.ChatUtil;

public final class PresetCommand extends Command {
	public PresetCommand() {
		super("preset", "ghost", "Loads a built-in config (ghost: everything set to look human)");
	}

	@Override
	public void execute(String[] args) throws CommandException {
		requireArgs(args, 1);
		if (!args[0].equalsIgnoreCase("ghost")) {
			throw new CommandException("Unknown preset '" + args[0] + "' (available: ghost)");
		}
		Presets.Result result = Presets.applyGhost();
		ChatUtil.info("Ghost preset loaded: " + result.switchedToGhost() + " modules switched to Ghost, "
			+ result.turnedOff() + " blatant modules turned off, " + result.settingsChanged() + " settings changed.");
	}
}
