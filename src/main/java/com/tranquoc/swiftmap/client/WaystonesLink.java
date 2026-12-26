package com.tranquoc.swiftmap.client;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.player.Player;

// Trụ dịch chuyển đã kích hoạt của mod Waystones. Gọi gián tiếp nên không có Waystones vẫn chạy.
final class WaystonesLink {
	record Stone(String name, BlockPos pos) {}

	private static final String API = "net.blay09.mods.waystones.api.";
	private static boolean usable = FabricLoader.getInstance().isModLoaded("waystones");
	private static Method activated;
	private static Method name;
	private static Method pos;
	private static Method dimension;
	private static List<Stone> stones = List.of();

	private WaystonesLink() {}

	static List<Stone> stones() {
		return stones;
	}

	static void refresh(Minecraft minecraft) {
		if (!usable) {
			return;
		}
		if (!MapConfig.current.waystones || minecraft.player == null) {
			stones = List.of();
			return;
		}
		try {
			if (activated == null) {
				Class<?> stone = Class.forName(API + "Waystone");
				activated = Class.forName(API + "WaystonesAPI").getMethod("getActivatedWaystones", Player.class);
				name = stone.getMethod("getEffectiveName");
				pos = stone.getMethod("getPos");
				dimension = stone.getMethod("getDimension");
			}
			String here = MapSession.dimension();
			List<Stone> found = new ArrayList<>();
			for (Object stone : (Collection<?>) activated.invoke(null, minecraft.player)) {
				if (((ResourceKey<?>) dimension.invoke(stone)).identifier().toString().equals(here)) {
					found.add(new Stone(((Component) name.invoke(stone)).getString(), (BlockPos) pos.invoke(stone)));
				}
			}
			stones = found;
		} catch (ReflectiveOperationException | RuntimeException | LinkageError problem) {
			usable = false;
			stones = List.of();
			SwiftMapClient.LOGGER.warn("Waystones cannot be shown on the map", problem);
		}
	}
}
