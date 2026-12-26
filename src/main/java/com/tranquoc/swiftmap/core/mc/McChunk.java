package com.tranquoc.swiftmap.core.mc;

import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

// Chỗ khác nhau giữa 26.3 và 26.4 (mỗi nhánh giữ bản riêng, xem .gitattributes).
public final class McChunk {
	private McChunk() {}

	public static Biome biome(LevelChunk chunk, int x, int y, int z) {
		return chunk.getNoiseBiome(x >> 2, y >> 2, z >> 2).value();
	}

	// Tọa độ trong đoạn chunk, 0 tới 15.
	public static Biome biome(LevelChunkSection section, int x, int y, int z) {
		return section.getNoiseBiome(x >> 2, y >> 2, z >> 2).value();
	}
}
