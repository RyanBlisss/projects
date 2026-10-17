package dev.redline.command;

import dev.redline.Redline;
import dev.redline.command.commands.BindCommand;
import dev.redline.command.commands.GetCommand;
import dev.redline.command.commands.HelpCommand;
import dev.redline.command.commands.ListCommand;
import dev.redline.command.commands.PresetCommand;
import dev.redline.command.commands.AntiCheatCommand;
import dev.redline.command.commands.ProfileCommand;
import dev.redline.command.commands.SetCommand;
import dev.redline.command.commands.ToggleCommand;
import dev.redline.event.Listener;
import dev.redline.event.Priority;
import dev.redline.event.events.ChatSendEvent;
import dev.redline.util.ChatUtil;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Intercepts chat lines starting with {@link #prefix()} and runs them as commands.
 * Those lines are cancelled before they reach the network, so the server never sees them.
 */
public final class CommandManager {
	private final String prefix;
	private final List<Command> commands = new ArrayList<>();

	public CommandManager(String prefix) {
		this.prefix = prefix;
	}

	/** The single place where commands are listed. Add new commands here. */
	public void registerAll() {
		register(new ToggleCommand());
		register(new SetCommand());
		register(new GetCommand());
		register(new BindCommand());
		register(new ListCommand());
		register(new HelpCommand());
		register(new PresetCommand());
		register(new ProfileCommand());
		register(new AntiCheatCommand());
	}

	public void init() {
		registerAll();
		// HIGHEST: decide before anything else looks at the message.
		Redline.EVENTS.subscribe(new Listener<>(ChatSendEvent.class, this::onChat, Priority.HIGHEST, "CommandManager"));
	}

	public void register(Command command) {
		commands.add(command);
	}

	private void onChat(ChatSendEvent event) {
		String message = event.message();
		if (!message.startsWith(prefix)) {
			return;
		}
		event.cancel();
		dispatch(message.substring(prefix.length()));
	}

	public void dispatch(String line) {
		String[] parts = line.trim().split("\\s+");
		if (parts.length == 0 || parts[0].isEmpty()) {
			ChatUtil.error("Type " + prefix + "help for a list of commands");
			return;
		}

		Command command = find(parts[0]);
		if (command == null) {
			ChatUtil.error("Unknown command '" + parts[0] + "'. Type " + prefix + "help");
			return;
		}

		try {
			command.execute(Arrays.copyOfRange(parts, 1, parts.length));
		} catch (CommandException e) {
			ChatUtil.error(e.getMessage());
		} catch (RuntimeException e) {
			Redline.LOGGER.error("Command '{}' failed", line, e);
			ChatUtil.error("Command failed: " + e + " (see log)");
		}
	}

	public Command find(String name) {
		for (Command command : commands) {
			if (command.matches(name)) {
				return command;
			}
		}
		return null;
	}

	public List<Command> all() {
		return Collections.unmodifiableList(commands);
	}

	public String prefix() {
		return prefix;
	}
}
