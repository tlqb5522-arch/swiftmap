package com.tranquoc.swiftmap.core;

import com.tranquoc.swiftmap.core.mc.McChunk;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;

// Đọc một chunk thành 256 màu và 256 độ cao. Chạy ở luồng phụ: chỉ đọc, không đụng gì tới thế giới.
public final class ChunkScanner {
	// Quét từ mặt đất (thế giới thường) thay vì từ một tầng (Nether).
	public static final int SURFACE = Integer.MIN_VALUE;
	private static final int DEEPEST_WATER = 12;

	private ChunkScanner() {}

	public static void scan(LevelChunk chunk, int startY, int[] colors, short[] heights) {
		int baseX = chunk.getPos().getMinBlockX();
		int baseZ = chunk.getPos().getMinBlockZ();
		int bottom = chunk.getMinY();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int z = 0; z < 16; z++) {
			for (int x = 0; x < 16; x++) {
				int index = z * 16 + x;
				pos.set(baseX + x, 0, baseZ + z);
				int y = startY == SURFACE ? chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) : caveTop(chunk, pos, startY, bottom);
				colors[index] = 0;
				heights[index] = Short.MIN_VALUE;
				for (; y >= bottom; y--) {
					BlockState state = chunk.getBlockState(pos.setY(y));
					if (state.isAir()) {
						continue;
					}
					if (state.getFluidState().is(FluidTags.WATER)) {
						colors[index] = water(chunk, pos, y, bottom);
						heights[index] = (short) y;
						break;
					}
					int color = color(chunk, pos, state);
					if (color != 0) {
						colors[index] = color;
						heights[index] = (short) y;
						break;
					}
				}
			}
		}
	}

	// Nether: từ tầng của người chơi, nếu đang kẹt trong đá thì xuống tới khoảng trống đầu tiên.
	private static int caveTop(LevelChunk chunk, BlockPos.MutableBlockPos pos, int startY, int bottom) {
		int y = startY;
		while (y > bottom && !chunk.getBlockState(pos.setY(y)).isAir()) {
			y--;
		}
		return y;
	}

	private static int water(LevelChunk chunk, BlockPos.MutableBlockPos pos, int top, int bottom) {
		int tint = shade(biome(chunk, pos, top).getWaterColor(), 0.82f);
		int depth = 0;
		int floor = 0;
		for (int y = top; y >= bottom && depth < DEEPEST_WATER; y--) {
			BlockState state = chunk.getBlockState(pos.setY(y));
			if (!state.getFluidState().is(FluidTags.WATER)) {
				floor = color(chunk, pos, state);
				break;
			}
			depth++;
		}
		float water = Math.min(1f, 0.5f + depth * 0.05f);
		return floor == 0 ? tint : mix(floor, tint, water);
	}

	// 0 = khối không hiện trên bản đồ (kính, cỏ, hoa...), nhìn xuyên xuống dưới.
	private static int color(LevelChunk chunk, BlockPos pos, BlockState state) {
		MapColor map = state.getMapColor(chunk, pos);
		if (map == MapColor.NONE) {
			return 0;
		}
		Block block = state.getBlock();
		if (map == MapColor.PLANT) {
			if (block instanceof LeavesBlock) {
				int leaves = block == Blocks.SPRUCE_LEAVES ? 0x619961 : block == Blocks.BIRCH_LEAVES ? 0x80A755 : biome(chunk, pos, pos.getY()).getFoliageColor();
				return shade(leaves, 0.62f);
			}
			if (!(block instanceof CropBlock) && state.getCollisionShape(chunk, pos).isEmpty()) {
				return 0;
			}
		}
		if (state.getFluidState().is(FluidTags.LAVA)) {
			// Màu bản đồ gốc của dung nham là đỏ tươi, rất chói khi cả biển dung nham hiện lên.
			return 0xFFD9661C;
		}
		if (block == Blocks.GRASS_BLOCK) {
			return shade(biome(chunk, pos, pos.getY()).getGrassColor(pos.getX(), pos.getZ()), 0.72f);
		}
		return shade(map.col, 0.86f);
	}

	private static Biome biome(LevelChunk chunk, BlockPos pos, int y) {
		return McChunk.biome(chunk, pos.getX(), y, pos.getZ());
	}

	static int shade(int rgb, float light) {
		int r = Math.min(255, (int) ((rgb >> 16 & 255) * light));
		int g = Math.min(255, (int) ((rgb >> 8 & 255) * light));
		int b = Math.min(255, (int) ((rgb & 255) * light));
		return 0xFF000000 | r << 16 | g << 8 | b;
	}

	private static int mix(int from, int to, float amount) {
		int r = (int) ((from >> 16 & 255) * (1 - amount) + (to >> 16 & 255) * amount);
		int g = (int) ((from >> 8 & 255) * (1 - amount) + (to >> 8 & 255) * amount);
		int b = (int) ((from & 255) * (1 - amount) + (to & 255) * amount);
		return 0xFF000000 | r << 16 | g << 8 | b;
	}
}
