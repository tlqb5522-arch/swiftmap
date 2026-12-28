package com.tranquoc.swiftmap.client;

import com.tranquoc.swiftmap.core.CaveNames;
import com.tranquoc.swiftmap.core.MapChunk;
import com.tranquoc.swiftmap.core.WorldFiles;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.Heightmap;
import org.jspecify.annotations.Nullable;

// Bảng nhỏ ở chỗ con trỏ trên bản đồ lớn: quần xã; xem tầng hang hay Nether thì thêm Y của nền, và dưới đất thì là tên hang
// chứ không phải tên quần xã trên mặt đất. Chunk đang mở thì hỏi ngay; xa hơn thì đọc từ tệp thế giới (chỉ chơi đơn).
// Chỉ trả lời cho chỗ đã có trên bản đồ. Mỗi lúc một câu hỏi, câu trả lời tới sau vài phần trăm giây.
final class Biomes {
	private static final TagKey<Biome> CAVE = TagKey.create(Registries.BIOME, Identifier.fromNamespaceAndPath("c", "is_cave"));
	private static final TagKey<Biome> UNDERGROUND = TagKey.create(Registries.BIOME, Identifier.fromNamespaceAndPath("c", "is_underground"));

	private static List<Component> lines = List.of();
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
		lines = List.of();
		saved = null;
		savedPos = Long.MIN_VALUE;
	}

	static List<Component> at(ResourceKey<Level> dimension, int x, int z) {
		// Quần xã lưu theo ô 4 khối, nhưng độ cao nền hang thì mỗi khối một khác.
		boolean deep = MapSession.viewLayer() != MapSession.SURFACE;
		int cellX = deep ? x : x & ~3;
		int cellZ = deep ? z : z & ~3;
		if (!busy && (cellX != askedX || cellZ != askedZ)) {
			askedX = cellX;
			askedZ = cellZ;
			busy = true;
			int mine = turn;
			Minecraft minecraft = Minecraft.getInstance();
			MapSession.worker().heightAt(x, z).thenAccept(height -> minecraft.execute(() -> {
				if (mine == turn) {
					if (height == null) {
						answer(List.of());
					} else {
						find(dimension, x, height, z, deep, mine);
					}
				}
			}));
		}
		return lines;
	}

	private static void answer(List<Component> text) {
		lines = text;
		busy = false;
	}

	private static void find(ResourceKey<Level> dimension, int x, int y, int z, boolean deep, int mine) {
		Minecraft minecraft = Minecraft.getInstance();
		ClientLevel level = minecraft.level;
		if (level != null && level.dimension().equals(dimension) && level.getChunkSource().hasChunk(x >> 4, z >> 4)) {
			boolean covered = deep && level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) > y + CaveNames.ROOM;
			answer(describe(dimension, level.getBiome(new BlockPos(x, deep ? y + 1 : y, z)), y, deep, covered));
			return;
		}
		ServerLevel server = MapSession.saved(dimension);
		if (server == null) {
			answer(List.of());
			return;
		}
		long pos = ChunkPos.pack(x >> 4, z >> 4);
		if (pos == savedPos) {
			answer(read(server, dimension, x, y, z, deep));
			return;
		}
		WorldFiles.read(server, new ChunkPos(x >> 4, z >> 4)).whenComplete((chunk, problem) -> minecraft.execute(() -> {
			if (mine == turn) {
				savedPos = pos;
				saved = chunk;
				answer(read(server, dimension, x, y, z, deep));
			}
		}));
	}

	private static List<Component> read(ServerLevel server, ResourceKey<Level> dimension, int x, int y, int z, boolean deep) {
		if (saved == null) {
			return List.of();
		}
		Biome biome = saved.biome(x, deep ? y + 1 : y, z);
		return describe(dimension, server.registryAccess().lookupOrThrow(Registries.BIOME).wrapAsHolder(biome), y, deep,
				deep && CaveNames.covered(saved, x, y, z));
	}

	private static List<Component> describe(ResourceKey<Level> dimension, Holder<Biome> biome, int y, boolean deep, boolean covered) {
		Component name = biome.unwrapKey().<Component>map(key -> Component.translatable(key.identifier().toLanguageKey("biome"))).orElse(null);
		// Hang thường mang quần xã của mặt đất phía trên (cả trong F3 của game), nên phải tự gọi tên.
		if (covered && !MapSession.layered(dimension) && !biome.is(CAVE) && !biome.is(UNDERGROUND)) {
			name = Component.translatable(CaveNames.plain(y + 1));
		}
		List<Component> out = new ArrayList<>(2);
		if (name != null) {
			out.add(name);
		}
		if (deep) {
			out.add(Component.translatable("swiftmap.height", y + 1)); // chỗ đặt chân, như Y trong F3
		}
		return out;
	}
}
