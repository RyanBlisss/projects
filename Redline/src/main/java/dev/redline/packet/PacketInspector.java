package dev.redline.packet;

import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Lists a packet's fields generically (record components, otherwise declared fields up the class
 * hierarchy), so every packet can be inspected without per-packet code.
 */
public final class PacketInspector {
	public record Line(String name, String value) {
	}

	private static final int MAX_VALUE = 160;

	private PacketInspector() {
	}

	public static List<Line> fields(Packet<?> packet) {
		List<Line> out = new ArrayList<>();
		if (packet == null) {
			out.add(new Line("payload", "not kept (large chunk/light data)"));
			return out;
		}
		try {
			if (packet.getClass().isRecord()) {
				for (RecordComponent component : packet.getClass().getRecordComponents()) {
					component.getAccessor().setAccessible(true);
					out.add(new Line(component.getName(), format(component.getAccessor().invoke(packet))));
				}
			} else {
				for (Class<?> type = packet.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
					for (Field field : type.getDeclaredFields()) {
						if (Modifier.isStatic(field.getModifiers())) {
							continue;
						}
						field.setAccessible(true);
						out.add(new Line(field.getName(), format(field.get(packet))));
					}
				}
			}
		} catch (ReflectiveOperationException | RuntimeException e) {
			out.add(new Line("error", e.toString()));
		}
		if (out.isEmpty()) {
			out.add(new Line("(no fields)", ""));
		}
		return out;
	}

	static String format(Object value) {
		String text = switch (value) {
			case null -> "null";
			case Double d -> String.format(Locale.ROOT, "%.5f", d);
			case Float f -> String.format(Locale.ROOT, "%.4f", f);
			case String s -> "\"" + s + "\"";
			case Component c -> "\"" + c.getString() + "\"";
			case Optional<?> o -> o.map(PacketInspector::format).orElse("empty");
			case Enum<?> e -> e.name();
			case Holder<?> h -> h.unwrapKey().map(k -> k.identifier().toString()).orElse(String.valueOf(h.value()));
			case Collection<?> c -> "[" + c.size() + "] " + c.stream().limit(3).map(PacketInspector::format).collect(Collectors.joining(", "))
				+ (c.size() > 3 ? ", …" : "");
			default -> value.getClass().isArray()
				? value.getClass().getComponentType().getSimpleName() + "[" + Array.getLength(value) + "]"
				: value.toString();
		};
		return text.length() > MAX_VALUE ? text.substring(0, MAX_VALUE) + "…" : text;
	}
}
