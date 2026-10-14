package dev.redline.module;

/**
 * How visible a module's behavior is to a server.
 * <ul>
 *   <li><b>Ghost</b>: stays within what a skilled legit player could produce.</li>
 *   <li><b>Blatant</b>: obviously impossible for a vanilla client.</li>
 * </ul>
 * Modules supporting both start as Ghost and expose a {@code Style} setting.
 */
public enum Style {
	Ghost,
	Blatant
}
