package com.tranquoc.swiftmap.client;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

// Trụ dịch chuyển của mod Waystones: trụ đã kích hoạt, và ở chơi đơn thì cả trụ chưa kích hoạt quanh mình.
// Gọi gián tiếp nên không có Waystones vẫn chạy.
final class WaystonesLink {
	record Stone(String name, BlockPos pos, String dimension) {}

	private static final String API = "net.blay09.mods.waystones.api.";
	// Trụ chưa kích hoạt chỉ báo trong tầm này.
	private static final int NEARBY = 512;
	private static volatile boolean usable = FabricLoader.getInstance().isModLoaded("waystones");
	private static Method activated;
	private static Method name;
	private static Method pos;
	private static Method dimension;
	private static Method all;
	private static Method isActivated;
	private static Method kind;
	private static Method valid;
	private static Object waystoneKind;
	private static List<Stone> stones = List.of();
	private static List<Stone> unseen = List.of();
	private static volatile List<Stone> asked = List.of(); // máy chủ trong game trả lời, chưa bỏ trụ đã lấy đi

	private WaystonesLink() {}

	// Trụ chưa kích hoạt, gần nhất đứng đầu.
	static List<Stone> unseen(String dimension) {
		return in(dimension, unseen);
	}

	static List<Stone> stones(String dimension) {
		return in(dimension, stones);
	}

	private static List<Stone> in(String dimension, List<Stone> from) {
		List<Stone> there = new ArrayList<>();
		for (Stone stone : from) {
			if (stone.dimension().equals(dimension)) {
				there.add(stone);
			}
		}
		return there;
	}

	// Rời thế giới: trụ của thế giới cũ không được đem đi dò ở thế giới mới.
	static void clear() {
		stones = List.of();
		unseen = List.of();
		asked = List.of();
	}

	static void refresh(Minecraft minecraft) {
		if (!usable) {
			return;
		}
		if (!MapConfig.current.waystones || minecraft.player == null || minecraft.level == null) {
			stones = List.of();
			unseen = List.of();
			return;
		}
		try {
			if (activated == null) {
				Class<?> stone = Class.forName(API + "Waystone");
				activated = Class.forName(API + "WaystonesAPI").getMethod("getActivatedWaystones", Player.class);
				name = stone.getMethod("getEffectiveName");
				pos = stone.getMethod("getPos");
				dimension = stone.getMethod("getDimension");
				kind = stone.getMethod("getWaystoneKind");
				valid = stone.getMethod("isValid");
				all = Class.forName(API + "WaystonesAPI").getMethod("getAllWaystones", MinecraftServer.class);
				isActivated = Class.forName(API + "WaystonesAPI").getMethod("isWaystoneActivated", Player.class, stone);
				waystoneKind = Class.forName(API + "WaystoneKinds").getField("WAYSTONE").get(null);
			}
			List<Stone> found = new ArrayList<>();
			for (Object stone : (Collection<?>) activated.invoke(null, minecraft.player)) {
				found.add(read(stone));
			}
			stones = TakenStones.standing(minecraft.level, found);
			// Máy chơi không được báo về trụ chưa kích hoạt; chơi đơn thì hỏi thẳng máy chủ trong game, ở đúng luồng của nó.
			IntegratedServer server = minecraft.getSingleplayerServer();
			if (server == null || !MapConfig.current.unseenWaystones) {
				asked = List.of();
				unseen = List.of();
			} else {
				unseen = TakenStones.standing(minecraft.level, asked);
				UUID me = minecraft.player.getUUID();
				server.execute(() -> readUnseen(server, me));
			}
		} catch (ReflectiveOperationException | RuntimeException | LinkageError problem) {
			usable = false;
			stones = List.of();
			unseen = List.of();
			SwiftMapClient.LOGGER.warn("Waystones cannot be shown on the map", problem);
		}
	}

	private static Stone read(Object stone) throws ReflectiveOperationException {
		return new Stone(((Component) name.invoke(stone)).getString(), (BlockPos) pos.invoke(stone), ((ResourceKey<?>) dimension.invoke(stone)).identifier().toString());
	}

	private static void readUnseen(IntegratedServer server, UUID me) {
		ServerPlayer player = server.getPlayerList().getPlayer(me);
		if (player == null || !usable) {
			return;
		}
		try {
			List<Stone> found = new ArrayList<>();
			for (Object stone : (Collection<?>) all.invoke(null, server)) {
				BlockPos at = (BlockPos) pos.invoke(stone);
				if (waystoneKind.equals(kind.invoke(stone)) && player.level().dimension().equals(dimension.invoke(stone)) && distance(player, at) <= (double) NEARBY * NEARBY
						&& (boolean) valid.invoke(stone) && !(boolean) isActivated.invoke(null, player, stone)) {
					found.add(read(stone));
				}
			}
			found.sort(Comparator.comparingDouble(stone -> distance(player, stone.pos())));
			asked = List.copyOf(found);
		} catch (ReflectiveOperationException | RuntimeException | LinkageError problem) {
			usable = false;
			asked = List.of();
			SwiftMapClient.LOGGER.warn("Waystones cannot be shown on the map", problem);
		}
	}

	private static double distance(Player player, BlockPos at) {
		double dx = at.getX() + 0.5 - player.getX();
		double dz = at.getZ() + 0.5 - player.getZ();
		return dx * dx + dz * dz;
	}
}
