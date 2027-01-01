package com.tranquoc.swiftmap.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.minecart.MinecartChest;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.phys.AABB;

// Xe mỏ có rương trong khu mỏ bỏ hoang. Phải tới tận khu mỏ thì mới báo, và báo hết xe chưa mở của riêng khu mỏ đó.
// Chơi đơn thì hỏi máy chủ trong game (nó biết khu mỏ nào và rương mở chưa); máy chủ khác thì chỉ thấy xe ở gần, mình mở rồi thì bỏ.
final class Carts {
	record Cart(UUID id, BlockPos pos, String dimension) {}

	// Đứng cách đường hầm của khu mỏ chừng này là coi như đã gặp.
	private static final int MEET = 10;
	// Trên máy chủ khác: không biết có khu mỏ hay không nên chỉ báo xe ở gần.
	private static final double CLOSE = 48;
	private static final double CLOSE_HEIGHT = 16;

	// Một lần vào thế giới. Chỉ luồng máy chủ sửa; rời thế giới thì bỏ cả cục nên việc đang dở không lẫn sang thế giới mới.
	private static final class Visit {
		final Map<String, Map<Long, BoundingBox>> shafts = new HashMap<>();
		final Map<UUID, Cart> carts = new HashMap<>();
	}

	private static volatile Visit visit = new Visit();
	private static volatile List<Cart> carts = List.of();
	private static final Set<UUID> opened = new HashSet<>();

	private Carts() {}

	static void listen() {
		UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
			if (level.isClientSide() && entity instanceof MinecartChest) {
				opened.add(entity.getUUID());
			}
			return InteractionResult.PASS;
		});
	}

	static void clear() {
		visit = new Visit();
		carts = List.of();
		opened.clear();
	}

	// Gần nhất đứng đầu.
	static List<Cart> in(String dimension, double x, double y, double z) {
		if (!MapConfig.current.carts) {
			return List.of();
		}
		return carts.stream().filter(cart -> cart.dimension().equals(dimension)).sorted(Comparator.comparingDouble(cart -> cart.pos().distToCenterSqr(x, y, z))).toList();
	}

	static void refresh(Minecraft minecraft) {
		LocalPlayer player = minecraft.player;
		if (!MapConfig.current.carts || player == null || minecraft.level == null) {
			carts = List.of();
			return;
		}
		MinecraftServer server = minecraft.getSingleplayerServer();
		if (server != null) {
			Visit now = visit;
			UUID me = player.getUUID();
			server.execute(() -> ask(server, me, now));
			return;
		}
		List<Cart> found = new ArrayList<>();
		if (!MapSession.onSurface()) {
			for (Entity entity : minecraft.level.entitiesForRendering()) {
				if (entity instanceof MinecartChest && !opened.contains(entity.getUUID()) && entity.distanceToSqr(player) < CLOSE * CLOSE && Math.abs(entity.getY() - player.getY()) < CLOSE_HEIGHT) {
					found.add(cart(entity));
				}
			}
		}
		carts = found;
	}

	private static Cart cart(Entity entity) {
		return new Cart(entity.getUUID(), entity.blockPosition(), entity.level().dimension().identifier().toString());
	}

	private static void ask(MinecraftServer server, UUID me, Visit now) {
		ServerPlayer player = server.getPlayerList().getPlayer(me);
		if (player == null || now != visit) {
			return;
		}
		ServerLevel level = player.level();
		String dimension = level.dimension().identifier().toString();
		Map<Long, BoundingBox> shafts = now.shafts.computeIfAbsent(dimension, key -> new HashMap<>());
		meet(level, player.blockPosition(), shafts);
		Map<UUID, Cart> waiting = new HashMap<>();
		for (BoundingBox shaft : shafts.values()) {
			for (MinecartChest cart : level.getEntitiesOfClass(MinecartChest.class, AABB.of(shaft).inflate(4), cart -> cart.isAlive() && cart.getContainerLootTable() != null)) {
				waiting.put(cart.getUUID(), cart(cart));
			}
		}
		// Chỗ đang mở mà không còn thấy thì là đã mở rương hoặc xe bị phá. Chỗ đã đi xa thì vẫn nhớ.
		now.carts.values().removeIf(cart -> cart.dimension().equals(dimension) && !waiting.containsKey(cart.id()) && level.areEntitiesLoaded(ChunkPos.pack(cart.pos())));
		now.carts.putAll(waiting);
		if (now == visit) {
			carts = List.copyOf(now.carts.values());
		}
	}

	// Thêm những khu mỏ có đường hầm sát chỗ đang đứng.
	private static void meet(ServerLevel level, BlockPos pos, Map<Long, BoundingBox> shafts) {
		var structures = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
		for (int i = 0; i < 9; i++) {
			int x = (pos.getX() >> 4) + i % 3 - 1;
			int z = (pos.getZ() >> 4) + i / 3 - 1;
			if (!level.hasChunk(x, z)) {
				continue;
			}
			for (StructureStart start : level.structureManager().startsForStructure(x, z, structure -> mineshaft(structures.getKey(structure)))) {
				long key = start.getChunkPos().pack();
				if (!shafts.containsKey(key) && start.getPieces().stream().anyMatch(piece -> piece.getBoundingBox().inflatedBy(MEET).isInside(pos))) {
					shafts.put(key, start.getBoundingBox());
				}
			}
		}
	}

	// Khu mỏ của game và của các mod công trình (Repurposed Structures đặt tên có chữ "mineshaft").
	private static boolean mineshaft(Identifier id) {
		return id != null && id.getPath().contains("mineshaft");
	}
}
