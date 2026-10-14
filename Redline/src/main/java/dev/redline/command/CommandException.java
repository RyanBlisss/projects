package dev.redline.command;

/** A user-facing command error. The message is shown in chat as-is. */
public final class CommandException extends Exception {
	public CommandException(String message) {
		super(message);
	}
}
