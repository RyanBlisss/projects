package dev.redline.command;

import dev.redline.Redline;
import dev.redline.module.Module;

import java.util.List;

/**
 * A client-side chat command. Register new commands in {@link CommandManager#registerAll()}.
 */
public abstract class Command {
	private final String name;
	private final List<String> aliases;
	private final String usage;
	private final String description;

	protected Command(String name, String usage, String description, String... aliases) {
		this.name = name;
		this.usage = usage;
		this.description = description;
		this.aliases = List.of(aliases);
	}

	/** @param args the words after the command name, already split on whitespace */
	public abstract void execute(String[] args) throws CommandException;

	public String name() {
		return name;
	}

	public List<String> aliases() {
		return aliases;
	}

	/** Arguments only, e.g. {@code "<module> <setting> <value>"}. */
	public String usage() {
		return usage;
	}

	public String description() {
		return description;
	}

	public boolean matches(String input) {
		return name.equalsIgnoreCase(input) || aliases.stream().anyMatch(input::equalsIgnoreCase);
	}

	protected final void requireArgs(String[] args, int count) throws CommandException {
		if (args.length < count) {
			throw new CommandException("Usage: " + Redline.commands().prefix() + name + " " + usage);
		}
	}

	protected static Module findModule(String name) throws CommandException {
		Module module = Redline.modules().get(name);
		if (module == null) {
			throw new CommandException("Unknown module '" + name + "'. See " + Redline.commands().prefix() + "list");
		}
		return module;
	}
}
