package com.tranquoc.swiftmap.core;

import com.tranquoc.swiftmap.core.mc.McChunk;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import org.jspecify.annotations.Nullable;

// Thứ bộ quét cần biết về một chunk, dù nó đang ở trong game hay vừa đọc từ đĩa.
public interface MapChunk {
	int x();

	int z();

	BlockGetter blocks();

	// Khối cao nhất của cột, x và z từ 0 tới 15.
	int surface(int x, int z);

	Biome biome(int x, int y, int z);

	// Đoạn 16 khối thứ index đếm từ đáy thế giới; null = trống.
	@Nullable LevelChunkSection section(int index);

	static MapChunk of(LevelChunk chunk) {
		return new Live(chunk);
	}

	record Live(LevelChunk chunk) implements MapChunk {
		@Override
		public int x() {
			return chunk.getPos().x();
		}

		@Override
		public int z() {
			return chunk.getPos().z();
		}

		@Override
		public BlockGetter blocks() {
			return chunk;
		}

		@Override
		public int surface(int x, int z) {
			return chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
		}

		@Override
		public Biome biome(int x, int y, int z) {
			return McChunk.biome(chunk, x, y, z);
		}

		@Override
		public @Nullable LevelChunkSection section(int index) {
			return index < 0 || index >= chunk.getSectionsCount() ? null : chunk.getSection(index);
		}
	}
}
