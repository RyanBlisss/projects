package dev.redline.command.commands;

import dev.redline.Redline;
import dev.redline.command.Command;
import dev.redline.command.CommandException;
import dev.redline.config.AntiCheats;
import dev.redline.module.Module;
import dev.redline.setting.NumberSetting;
import dev.redline.setting.Setting;
import dev.redline.util.ChatUtil;

import java.util.Locale;
import java.util.Map;

/**
 * Anti-cheat targets for testing several anti-cheats (see {@link AntiCheats}):
 * <pre>
 * .ac list                          targets, and which one is selected
 * .ac use &lt;name&gt; | .ac off           select one (loads its profile, applies its limits) / none
 * .ac new &lt;name&gt; [profile]           create one, optionally loading a profile when selected
 * .ac delete &lt;name&gt;
 * .ac show [name]                   its profile, blatant rule and limits
 * .ac blatant &lt;on|off&gt;              allow blatant on the selected target
 * .ac limit &lt;module&gt; &lt;setting&gt; &lt;max|none&gt;   cap a number setting on the selected target
 * .ac profile &lt;profile|none&gt;         the profile the selected target loads
 * </pre>
 */
public final class AntiCheatCommand extends Command {
	public AntiCheatCommand() {
		super("ac", "list | use <name> | off | new <name> [profile] | delete <name> | show [name] | blatant <on|off> | limit <module> <setting> <max|none> | profile <name|none>",
			"Anti-cheat targets: per-AC profile and setting limits", "anticheat");
	}

	@Override
	public void execute(String[] args) throws CommandException {
		requireArgs(args, 1);
		AntiCheats acs = Redline.antiCheats();
		String action = args[0].toLowerCase(Locale.ROOT);
		switch (action) {
			case "list" -> ChatUtil.info(acs.names().isEmpty() ? "No anti-cheat targets yet (.ac new <name>)."
				: "Targets: " + String.join(", ", acs.names()) + " (selected: " + (acs.activeName().isEmpty() ? "none" : acs.activeName()) + ")");
			case "use" -> {
				requireArgs(args, 2);
				if (acs.get(args[1]) == null) {
					throw new CommandException("No target named '" + args[1] + "' (.ac list)");
				}
				acs.select(args[1]);
				ChatUtil.info("Testing against '" + args[1] + "'.");
			}
			case "off", "none" -> {
				acs.select("");
				ChatUtil.info("No anti-cheat target: your own values, everything allowed.");
			}
			case "new" -> {
				requireArgs(args, 2);
				AntiCheats.Target target = acs.create(args[1]);
				if (args.length >= 3) {
					setProfile(target, args[2]);
				}
				ChatUtil.info("Created target '" + args[1] + "'. Select it with .ac use " + args[1] + ".");
			}
			case "delete" -> {
				requireArgs(args, 2);
				if (!acs.delete(args[1])) {
					throw new CommandException("No target named '" + args[1] + "'.");
				}
				ChatUtil.info("Deleted target '" + args[1] + "'.");
			}
			case "show" -> {
				String name = args.length >= 2 ? args[1] : acs.activeName();
				AntiCheats.Target target = acs.get(name);
				if (target == null) {
					throw new CommandException(name.isEmpty() ? "No target selected." : "No target named '" + name + "'.");
				}
				StringBuilder limits = new StringBuilder();
				for (Map.Entry<String, Double> limit : target.limits().entrySet()) {
					limits.append(limits.isEmpty() ? "" : ", ").append(limit.getKey()).append(" ≤ ").append(limit.getValue());
				}
				ChatUtil.info(name + ": profile " + (target.profile().isEmpty() ? "-" : target.profile()) + ", blatant "
					+ (target.allowBlatant() ? "allowed" : "off") + ", limits: " + (limits.isEmpty() ? "none" : limits));
			}
			case "blatant" -> {
				requireArgs(args, 2);
				AntiCheats.Target target = selected(acs);
				target.allowBlatant = parseOnOff(args[1]);
				acs.refresh();
				ChatUtil.info("Blatant " + (target.allowBlatant() ? "allowed" : "off") + " on '" + acs.activeName() + "'.");
			}
			case "limit" -> {
				requireArgs(args, 4);
				AntiCheats.Target target = selected(acs);
				Module module = findModule(args[1]);
				Setting<?> setting = module.getSetting(args[2]);
				if (!(setting instanceof NumberSetting number)) {
					throw new CommandException(module.name() + " has no number setting '" + args[2] + "'.");
				}
				if (args[3].equalsIgnoreCase("none")) {
					target.limits().remove(setting.key());
					ChatUtil.info("Removed the limit on " + setting.key() + ".");
				} else {
					double max;
					try {
						max = Double.parseDouble(args[3]);
					} catch (NumberFormatException e) {
						throw new CommandException("'" + args[3] + "' is not a number.");
					}
					target.limits().put(setting.key(), Math.clamp(max, number.min(), number.max()));
					ChatUtil.info(setting.key() + " ≤ " + target.limits().get(setting.key()) + " on '" + acs.activeName() + "'.");
				}
				acs.refresh();
			}
			case "profile" -> {
				requireArgs(args, 2);
				setProfile(selected(acs), args[1]);
				ChatUtil.info("'" + acs.activeName() + "' now loads profile " + (args[1].equalsIgnoreCase("none") ? "-" : args[1]) + ".");
			}
			default -> throw new CommandException("Unknown action '" + action + "' (" + usage() + ")");
		}
		Redline.config().persist();
	}

	private static AntiCheats.Target selected(AntiCheats acs) throws CommandException {
		AntiCheats.Target target = acs.get(acs.activeName());
		if (target == null) {
			throw new CommandException("Select a target first (.ac use <name>).");
		}
		return target;
	}

	private static void setProfile(AntiCheats.Target target, String profile) throws CommandException {
		if (profile.equalsIgnoreCase("none")) {
			target.profile = "";
			return;
		}
		if (!Redline.config().profiles().contains(profile)) {
			throw new CommandException("No profile named '" + profile + "' (.profile save " + profile + " first).");
		}
		target.profile = profile;
	}

	private static boolean parseOnOff(String value) throws CommandException {
		return switch (value.toLowerCase(Locale.ROOT)) {
			case "on", "true", "yes", "1" -> true;
			case "off", "false", "no", "0" -> false;
			default -> throw new CommandException("Use on or off.");
		};
	}
}
