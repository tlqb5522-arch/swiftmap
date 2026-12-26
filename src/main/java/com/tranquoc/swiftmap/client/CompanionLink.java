package com.tranquoc.swiftmap.client;

import com.tranquoc.swiftmap.core.SeasonColors;
import java.lang.reflect.Method;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;

// Nhà của bạn đồng hành (Soulfellow) và mùa trong năm (Soulfellow Extras). Gọi gián tiếp nên không có hai mod này vẫn chạy.
final class CompanionLink {
	private static boolean homesUsable = FabricLoader.getInstance().isModLoaded("soulfellow");
	private static boolean seasonUsable = FabricLoader.getInstance().isModLoaded("soulfellow_extras");
	private static Method home;
	private static Method season;
	private static Method day;
	private static Method seasonsOn;
	private static Method tint;
	private static Method snow;
	private static int colors;
	private static int daysPerSeason;
	private static volatile List<GlobalPos> homes = List.of();
	private static @Nullable Component seasonText;

	private CompanionLink() {}

	static List<GlobalPos> homes() {
		return MapConfig.current.companions ? homes : List.of();
	}

	static @Nullable Component season() {
		return MapConfig.current.season ? seasonText : null;
	}

	// Mùa để tô bản đồ (SeasonColors). Theo đúng cấu hình của Soulfellow Extras: tắt màu theo mùa ở đó thì bản đồ cũng thôi.
	static int colors() {
		return MapConfig.current.seasonColors ? colors : SeasonColors.NONE;
	}

	static void clear() {
		homes = List.of();
		seasonText = null;
	}

	static void refresh(Minecraft minecraft) {
		if (seasonUsable && minecraft.level != null) {
			try {
				if (season == null) {
					Class<?> manager = Class.forName("com.tranquoc.soulfellow.season.SeasonManager");
					season = manager.getMethod("currentSeason", Level.class);
					day = manager.getMethod("dayOfSeason", Level.class);
					// Thế giới có thể tắt mùa bằng luật chơi.
					seasonsOn = Class.forName("com.tranquoc.soulfellow.extras.ExtrasRules").getMethod("seasons");
					Class<?> climate = Class.forName("com.tranquoc.soulfellow.season.SeasonClimate");
					tint = climate.getMethod("tintSeason");
					snow = climate.getMethod("snowEnabled");
					daysPerSeason = manager.getField("DAYS_PER_SEASON").getInt(null);
				}
				colors = switch (((Enum<?>) tint.invoke(null)).name()) {
					case "SPRING" -> SeasonColors.SPRING;
					case "AUTUMN" -> SeasonColors.AUTUMN;
					case "WINTER" -> (boolean) snow.invoke(null) ? SeasonColors.WINTER : SeasonColors.WINTER_BARE;
					default -> SeasonColors.NONE;
				};
				if (!(boolean) seasonsOn.invoke(null)) {
					seasonText = null;
				} else {
					String name = ((Enum<?>) season.invoke(null, minecraft.level)).name().toLowerCase(Locale.ROOT);
					seasonText = Component.translatable("swiftmap.season", Component.translatable("soulfellow.season." + name), day.invoke(null, minecraft.level), daysPerSeason);
				}
			} catch (ReflectiveOperationException | RuntimeException | LinkageError problem) {
				seasonUsable = false;
				seasonText = null;
				SwiftMapClient.LOGGER.warn("The season cannot be shown on the map", problem);
			}
		}
		// Nhà chỉ máy chủ biết. Chơi đơn thì máy chủ nằm ngay trong game, hỏi ở đúng luồng của nó.
		IntegratedServer server = minecraft.getSingleplayerServer();
		if (homesUsable && server != null) {
			server.execute(() -> readHomes(server));
		}
	}

	private static void readHomes(IntegratedServer server) {
		if (!homesUsable) {
			return;
		}
		// Không thấy bạn đồng hành nào (đang ở xa, chưa nạp) thì giữ các nhà đã biết.
		Set<GlobalPos> found = new LinkedHashSet<>();
		boolean seen = false;
		try {
			for (ServerLevel level : server.getAllLevels()) {
				for (Entity entity : level.getAllEntities()) {
					if (!BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getNamespace().equals("soulfellow")) {
						continue;
					}
					if (home == null) {
						home = entity.getClass().getMethod("getHome");
					}
					if (home.getDeclaringClass().isInstance(entity)) {
						seen = true;
						if (home.invoke(entity) instanceof GlobalPos pos) {
							found.add(pos);
						}
					}
				}
			}
		} catch (ReflectiveOperationException | RuntimeException | LinkageError problem) {
			homesUsable = false;
			SwiftMapClient.LOGGER.warn("Companion homes cannot be shown on the map", problem);
			return;
		}
		if (seen) {
			homes = List.copyOf(found);
		}
	}
}
