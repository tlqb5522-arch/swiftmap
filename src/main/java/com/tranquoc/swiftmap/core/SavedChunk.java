package com.tranquoc.swiftmap.core;

import com.tranquoc.swiftmap.core.mc.McChunk;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import net.minecraft.world.level.material.FluidState;
import org.jspecify.annotations.Nullable;

// Chunk đọc từ tệp của thế giới, chỉ để tô bản đồ: không đưa vào game, không sinh thêm gì.
final class SavedChunk implements MapChunk, BlockGetter {
	private final int x;
	private final int z;
	private final int minY;
	private final int height;
	private final @Nullable LevelChunkSection[] sections;
	private int highest;

	SavedChunk(SerializableChunkData data, int minY, int height) {
		this.x = data.chunkPos().x();
		this.z = data.chunkPos().z();
		this.minY = minY;
		this.height = height;
		this.sections = new LevelChunkSection[height >> 4];
		this.highest = minY - 1;
		for (SerializableChunkData.SectionData section : data.sectionData()) {
			int index = section.y() - (minY >> 4);
			if (index >= 0 && index < sections.length && section.chunkSection() != null) {
				sections[index] = section.chunkSection();
				if (!section.chunkSection().hasOnlyAir()) {
					highest = Math.max(highest, (section.y() << 4) + 15);
				}
			}
		}
	}

	@Override
	public int x() {
		return x;
	}

	@Override
	public int z() {
		return z;
	}

	@Override
	public BlockGetter blocks() {
		return this;
	}

	@Override
	public int surface(int x, int z) {
		return highest;
	}

	@Override
	public Biome biome(int x, int y, int z) {
		LevelChunkSection section = sections[Math.clamp((y - minY) >> 4, 0, sections.length - 1)];
		if (section == null) {
			for (LevelChunkSection other : sections) {
				if (other != null) {
					section = other;
					break;
				}
			}
		}
		return McChunk.biome(section, x & 15, y & 15, z & 15);
	}

	@Override
	public @Nullable LevelChunkSection section(int index) {
		return index < 0 || index >= sections.length ? null : sections[index];
	}

	@Override
	public BlockState getBlockState(BlockPos pos) {
		int index = (pos.getY() - minY) >> 4;
		LevelChunkSection section = index < 0 || index >= sections.length ? null : sections[index];
		return section == null || section.hasOnlyAir() ? Blocks.AIR.defaultBlockState() : section.getBlockState(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15);
	}

	@Override
	public FluidState getFluidState(BlockPos pos) {
		return getBlockState(pos).getFluidState();
	}

	@Override
	public @Nullable BlockEntity getBlockEntity(BlockPos pos) {
		return null;
	}

	@Override
	public int getHeight() {
		return height;
	}

	@Override
	public int getMinY() {
		return minY;
	}
}
