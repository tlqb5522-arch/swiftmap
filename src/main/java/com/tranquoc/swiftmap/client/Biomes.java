package com.tranquoc.swiftmap.client;

import com.tranquoc.swiftmap.core.MapChunk;
import com.tranquoc.swiftmap.core.WorldFiles;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;

// Quần xã ở chỗ con trỏ trên bản đồ lớn. Chunk đang mở thì hỏi ngay; xa hơn thì đọc từ tệp thế giới (chỉ chơi đơn).
// Chỉ trả lời cho chỗ đã có trên bản đồ. Mỗi lúc một câu hỏi, câu trả lời tới sau vài phần trăm giây.
final class Biomes {
	private static @Nullable Component name;
	private static int askedX = Integer.MIN_VALUE;
	private static int askedZ;
	private static boolean busy;
	private static int turn;
	private static long savedPos = Long.MIN_VALUE;
	private static @Nullable MapChunk saved;

	private Biomes() {}

	static void reset() {
		turn++;
		busy = false;
		askedX = Integer.MIN_VALUE;
		name = null;
		saved = null;
		savedPos = Long.MIN_VALUE;
	}

	static @Nullable Component at(ResourceKey<Level> dimension, int x, int z) {
		// Quần xã lưu theo ô 4 khối.
		if (!busy && (x >> 2 != askedX || z >> 2 != askedZ)) {
			askedX = x >> 2;
			askedZ = z >> 2;
			busy = true;
			int mine = turn;
			Minecraft minecraft = Minecraft.getInstance();
			MapSession.worker().heightAt(x, z).thenAccept(height -> minecraft.execute(() -> {
				if (mine == turn) {
					if (height == null) {
						answer(null);
					} else {
						find(dimension, x, height, z, mine);
					}
				}
			}));
		}
		return name;
	}

	private static void answer(@Nullable Component text) {
		name = text;
		busy = false;
	}

	private static void find(ResourceKey<Level> dimension, int x, int y, int z, int mine) {
		Minecraft minecraft = Minecraft.getInstance();
		ClientLevel level = minecraft.level;
		if (level != null && level.dimension().equals(dimension) && level.getChunkSource().hasChunk(x >> 4, z >> 4)) {
			answer(level.getBiome(new BlockPos(x, y, z)).unwrapKey().map(key -> text(key.identifier())).orElse(null));
			return;
		}
		ServerLevel server = MapSession.saved(dimension);
		if (server == null) {
			answer(null);
			return;
		}
		long pos = ChunkPos.pack(x >> 4, z >> 4);
		if (pos == savedPos) {
			answer(read(server, x, y, z));
			return;
		}
		WorldFiles.read(server, new ChunkPos(x >> 4, z >> 4)).whenComplete((chunk, problem) -> minecraft.execute(() -> {
			if (mine == turn) {
				savedPos = pos;
				saved = chunk;
				answer(read(server, x, y, z));
			}
		}));
	}

	private static @Nullable Component read(ServerLevel server, int x, int y, int z) {
		if (saved == null) {
			return null;
		}
		Identifier id = server.registryAccess().lookupOrThrow(Registries.BIOME).getKey(saved.biome(x, y, z));
		return id == null ? null : text(id);
	}

	private static Component text(Identifier id) {
		return Component.translatable(id.toLanguageKey("biome"));
	}
}
