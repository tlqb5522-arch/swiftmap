package com.tranquoc.swiftmap.client;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

// Đọc điểm đánh dấu Xaero's Minimap để lại trong <thư mục game>/xaero/minimap/<thế giới>/dim%.../*.txt. Chỉ đọc, không sửa.
public final class XaeroPoints {
	// Thứ tự màu của Xaero.
	private static final int[] COLORS = {0x000000, 0x0000AA, 0x00AA00, 0x00AAAA, 0xAA0000, 0xAA00AA, 0xFFAA00, 0xAAAAAA, 0x555555, 0x5555FF, 0x55FF55, 0x55FFFF, 0xFF5555,
			0xFF55FF, 0xFFFF55, 0xFFFFFF, 0xC74EBD, 0x3AB3DA, 0x80C71F, 0xF38BAA, 0x835432};

	private XaeroPoints() {}

	// world: tên thư mục thế giới, hoặc địa chỉ máy chủ.
	public static @Nullable Path folder(Path game, String world, boolean server) {
		String wanted = (server ? "Multiplayer_" + withoutPort(world) : world).toLowerCase(Locale.ROOT);
		for (String root : new String[] {"xaero/minimap", "XaeroWaypoints"}) {
			Path base = game.resolve(root);
			if (!Files.isDirectory(base)) {
				continue;
			}
			try (DirectoryStream<Path> folders = Files.newDirectoryStream(base, Files::isDirectory)) {
				for (Path folder : folders) {
					if (decode(folder.getFileName().toString()).toLowerCase(Locale.ROOT).equals(wanted)) {
						return folder;
					}
				}
			} catch (IOException problem) {
				SwiftMapClient.LOGGER.warn("Cannot list {}", base, problem);
			}
		}
		return null;
	}

	private static String withoutPort(String address) {
		int colon = address.indexOf(':');
		return colon > 0 && colon == address.lastIndexOf(':') ? address.substring(0, colon) : address;
	}

	private static String decode(String name) {
		return name.replace("%us%", "_").replace("%fs%", "/").replace("%bs%", "\\").replace("%lb%", "[").replace("%rb%", "]");
	}

	public static List<Waypoints.Waypoint> read(Path world) {
		List<Waypoints.Waypoint> found = new ArrayList<>();
		try (DirectoryStream<Path> dimensions = Files.newDirectoryStream(world, "dim%*")) {
			for (Path folder : dimensions) {
				String dimension = dimension(folder.getFileName().toString().substring(4));
				if (dimension == null || !Files.isDirectory(folder)) {
					continue;
				}
				try (DirectoryStream<Path> files = Files.newDirectoryStream(folder, "*.txt")) {
					for (Path file : files) {
						for (String line : Files.readAllLines(file)) {
							Waypoints.Waypoint point = point(line, dimension);
							if (point != null) {
								found.add(point);
							}
						}
					}
				}
			}
		} catch (IOException problem) {
			SwiftMapClient.LOGGER.warn("Cannot read Xaero waypoints in {}", world, problem);
		}
		return found;
	}

	private static @Nullable String dimension(String name) {
		return switch (name) {
			case "0" -> "minecraft:overworld";
			case "-1" -> "minecraft:the_nether";
			case "1" -> "minecraft:the_end";
			// Chiều của mod: namespace$path, dấu / trong path thành %.
			default -> name.contains("$") ? name.replaceFirst("\\$", ":").replace('%', '/') : null;
		};
	}

	// waypoint:tên:viết tắt:x:y:z:màu:tắt:loại:bộ:...  loại 0 là điểm thường, còn lại là chỗ chết, điểm tạm: bỏ.
	private static Waypoints.@Nullable Waypoint point(String line, String dimension) {
		String[] parts = line.split(":", -1);
		if (parts.length < 9 || !parts[0].equalsIgnoreCase("waypoint") || !parts[8].equals("0")) {
			return null;
		}
		try {
			Waypoints.Waypoint point = new Waypoints.Waypoint();
			point.name = parts[1].replace("§§", ":");
			point.x = Integer.parseInt(parts[3]);
			point.y = parts[4].equals("~") ? 64 : Integer.parseInt(parts[4]);
			point.z = Integer.parseInt(parts[5]);
			int color = Integer.parseInt(parts[6]);
			// Đen thì chìm hẳn trên bản đồ.
			point.color = color <= 0 || color >= COLORS.length ? 0xFFFFFF : COLORS[color];
			point.shown = !parts[7].equals("true");
			point.dimension = dimension;
			return point;
		} catch (NumberFormatException broken) {
			return null;
		}
	}
}
