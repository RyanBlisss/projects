package dev.redline.command.commands;

import dev.redline.Redline;
import dev.redline.command.Command;
import dev.redline.command.CommandException;
import dev.redline.util.ChatUtil;

/**
 * Manages config profiles (all stored in the one {@code redline.json}):
 * {@code .profile list | load <name> | save [name] | delete <name>}.
 */
public final class ProfileCommand extends Command {
	public ProfileCommand() {
		super("profile", "list | load <name> | save [name] | delete <name>", "Saves, loads and manages config profiles", "p");
	}

	@Override
	public void execute(String[] args) throws CommandException {
		requireArgs(args, 1);
		String action = args[0].toLowerCase(java.util.Locale.ROOT);
		switch (action) {
			case "list" -> ChatUtil.info("Profiles: " + String.join(", ", Redline.config().profiles())
				+ " (active: " + Redline.config().activeProfile() + ")");
			case "load" -> {
				requireArgs(args, 2);
				if (!Redline.config().profiles().contains(args[1])) {
					throw new CommandException("No profile named '" + args[1] + "' (." + name() + " list)");
				}
				Redline.config().switchProfile(args[1]);
				ChatUtil.info("Loaded profile '" + args[1] + "'.");
			}
			case "save" -> {
				String target = args.length >= 2 ? args[1] : Redline.config().activeProfile();
				Redline.config().saveAs(target);
				ChatUtil.info("Saved the current settings as profile '" + target + "'.");
			}
			case "delete" -> {
				requireArgs(args, 2);
				if (!Redline.config().deleteProfile(args[1])) {
					throw new CommandException("Can't delete '" + args[1] + "' (unknown, or it's the active profile).");
				}
				ChatUtil.info("Deleted profile '" + args[1] + "'.");
			}
			default -> throw new CommandException("Unknown action '" + action + "' (list, load, save, delete)");
		}
	}
}
