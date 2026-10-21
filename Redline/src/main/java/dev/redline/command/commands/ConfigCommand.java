package dev.redline.command.commands;

import dev.redline.Redline;
import dev.redline.command.Command;
import dev.redline.command.CommandException;
import dev.redline.config.BuiltInConfigs;
import dev.redline.util.ChatUtil;

import java.util.List;
import java.util.Locale;

/**
 * Configs: your saved sets of module states, binds and settings (all in the one {@code redline.json}) and the
 * built-in ones ({@code ghost}):
 * {@code .config list | load <name> | save [name] | delete <name>}, or just {@code .config <name>} to load.
 * Replaces {@code .profile} and {@code .preset}, which still work as aliases.
 */
public final class ConfigCommand extends Command {
	private static final List<String> BUILT_IN = List.of("ghost");

	public ConfigCommand() {
		super("config", "list | load <name> | save [name] | delete <name>",
			"Saves, loads and manages configs. Built-in: ghost (everything set to look human)", "cfg", "profile", "p", "preset");
	}

	@Override
	public void execute(String[] args) throws CommandException {
		requireArgs(args, 1);
		String action = args[0].toLowerCase(Locale.ROOT);
		switch (action) {
			case "list" -> ChatUtil.info("Configs: " + String.join(", ", Redline.config().profiles())
				+ " (active: " + Redline.config().activeProfile() + ") · built-in: " + String.join(", ", BUILT_IN));
			case "load" -> {
				requireArgs(args, 2);
				load(args[1]);
			}
			case "save" -> {
				String target = args.length >= 2 ? args[1] : Redline.config().activeProfile();
				if (isBuiltIn(target)) {
					throw new CommandException("'" + target + "' is a built-in config; save under another name.");
				}
				Redline.config().saveAs(target);
				ChatUtil.info("Saved the current settings as config '" + target + "'.");
			}
			case "delete" -> {
				requireArgs(args, 2);
				if (isBuiltIn(args[1])) {
					throw new CommandException("Built-in configs can't be deleted.");
				}
				if (!Redline.config().deleteProfile(args[1])) {
					throw new CommandException("Can't delete '" + args[1] + "' (unknown, or it's the active config).");
				}
				ChatUtil.info("Deleted config '" + args[1] + "'.");
			}
			default -> {
				if (args.length == 1 && (isBuiltIn(args[0]) || Redline.config().profiles().contains(args[0]))) {
					load(args[0]); // .config ghost, .preset ghost, .profile mine
				} else {
					throw new CommandException("Unknown action '" + action + "' (list, load, save, delete)");
				}
			}
		}
	}

	private static boolean isBuiltIn(String name) {
		return BUILT_IN.contains(name.toLowerCase(Locale.ROOT));
	}

	private void load(String name) throws CommandException {
		if (isBuiltIn(name)) {
			BuiltInConfigs.Result result = BuiltInConfigs.applyGhost();
			ChatUtil.info("Ghost config loaded: " + result.switchedToGhost() + " modules switched to Ghost, "
				+ result.turnedOff() + " blatant modules turned off, " + result.settingsChanged() + " settings changed.");
			return;
		}
		if (!Redline.config().profiles().contains(name)) {
			throw new CommandException("No config named '" + name + "' (." + name() + " list)");
		}
		Redline.config().switchProfile(name);
		ChatUtil.info("Loaded config '" + name + "'.");
	}
}
