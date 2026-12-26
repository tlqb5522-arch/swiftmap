package com.tranquoc.swiftmap.core;

import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;

// Đọc một chunk thành 256 màu và 256 độ cao. Chạy ở luồng phụ: chỉ đọc, không đụng gì tới thế giới.
public final class ChunkScanner {
	// Quét từ mặt đất (thế giới thường) thay vì từ một tầng (Nether).
	public static final int SURFACE = Integer.MIN_VALUE;
	private static final int DEEPEST_WATER = 12;

	// Rừng lốm đốm vốn mùa thu quanh năm, cỏ ở đó không đổi màu. Phía máy chơi đặt, vì chỉ sổ quần xã mới biết tên.
	public static volatile Predicate<Biome> dappled = biome -> false;

	private ChunkScanner() {}

	public static void scan(MapChunk chunk, Layer layer, int[] colors, short[] heights) {
		BlockGetter blocks = chunk.blocks();
		int baseX = chunk.x() << 4;
		int baseZ = chunk.z() << 4;
		int bottom = blocks.getMinY();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int z = 0; z < 16; z++) {
			for (int x = 0; x < 16; x++) {
				int index = z * 16 + x;
				pos.set(baseX + x, 0, baseZ + z);
				int y = layer.top() == SURFACE ? chunk.surface(x, z) : caveTop(blocks, pos, layer.top(), Math.max(bottom, layer.lowest()));
				colors[index] = 0;
				heights[index] = Short.MIN_VALUE;
				boolean snowed = false;
				for (; y >= bottom; y--) {
					BlockState state = blocks.getBlockState(pos.setY(y));
					if (state.isAir()) {
						continue;
					}
					// Tuyết, băng chỉ có vì đang mùa Đông: lưu thứ nằm dưới, kẻo sang Hạ bản đồ vẫn trắng.
					if (state.is(Blocks.SNOW) && !SeasonColors.alwaysCold(biome(chunk, pos, y), y)) {
						snowed = true;
						continue;
					}
					if (state.is(Blocks.ICE) && !SeasonColors.alwaysCold(biome(chunk, pos, y), y)) {
						colors[index] = SeasonColors.tag(water(chunk, pos, y, bottom), SeasonColors.FROZEN, true);
						heights[index] = (short) y;
						break;
					}
					if (state.getFluidState().is(FluidTags.WATER)) {
						colors[index] = water(chunk, pos, y, bottom);
						heights[index] = (short) y;
						break;
					}
					int color = color(chunk, pos, state);
					if (color != 0) {
						colors[index] = snowed && color >>> 24 == 255 ? SeasonColors.tag(color, SeasonColors.PLAIN, true) : color;
						heights[index] = (short) y;
						break;
					}
				}
			}
		}
	}

	// Từ trần của tầng, xuống tới khoảng trống đầu tiên. Cả tầng toàn đá thì trả về số thật thấp: cột đó để trống.
	private static int caveTop(BlockGetter blocks, BlockPos.MutableBlockPos pos, int startY, int lowest) {
		for (int y = startY; y >= lowest; y--) {
			if (blocks.getBlockState(pos.setY(y)).isAir()) {
				return y;
			}
		}
		return Integer.MIN_VALUE;
	}

	private static int water(MapChunk chunk, BlockPos.MutableBlockPos pos, int top, int bottom) {
		int tint = shade(biome(chunk, pos, top).getWaterColor(), 0.82f);
		int depth = 0;
		int floor = 0;
		for (int y = top; y >= bottom && depth < DEEPEST_WATER; y--) {
			BlockState state = chunk.blocks().getBlockState(pos.setY(y));
			if (!state.getFluidState().is(FluidTags.WATER) && !(y == top && state.is(Blocks.ICE))) {
				floor = color(chunk, pos, state);
				floor = floor == 0 ? 0 : floor | 0xFF000000;
				break;
			}
			depth++;
		}
		float water = Math.min(1f, 0.5f + depth * 0.05f);
		return floor == 0 ? tint : mix(floor, tint, water);
	}

	// 0 = khối không hiện trên bản đồ (kính, cỏ, hoa...), nhìn xuyên xuống dưới.
	private static int color(MapChunk chunk, BlockPos pos, BlockState state) {
		MapColor map = state.getMapColor(chunk.blocks(), pos);
		if (map == MapColor.NONE) {
			return 0;
		}
		Block block = state.getBlock();
		if (map == MapColor.PLANT) {
			if (block instanceof LeavesBlock) {
				int leaves = block == Blocks.SPRUCE_LEAVES ? 0x619961 : block == Blocks.BIRCH_LEAVES ? 0x80A755 : biome(chunk, pos, pos.getY()).getFoliageColor();
				int kind = SeasonColors.leafKind(block);
				int color = shade(leaves, 0.62f);
				return kind == SeasonColors.PLAIN ? color : SeasonColors.tag(color, kind, SeasonColors.coldInWinter(biome(chunk, pos, pos.getY())));
			}
			if (!(block instanceof CropBlock) && state.getCollisionShape(chunk.blocks(), pos).isEmpty()) {
				return 0;
			}
		}
		if (state.getFluidState().is(FluidTags.LAVA)) {
			// Màu bản đồ gốc của dung nham là đỏ tươi, rất chói khi cả biển dung nham hiện lên.
			return 0xFFD9661C;
		}
		if (block == Blocks.GRASS_BLOCK) {
			Biome biome = biome(chunk, pos, pos.getY());
			return SeasonColors.tag(shade(biome.getGrassColor(pos.getX(), pos.getZ()), 0.72f), dappled.test(biome) ? SeasonColors.DAPPLED_GRASS : SeasonColors.GRASS,
					SeasonColors.coldInWinter(biome));
		}
		return shade(map.col, 0.86f);
	}

	private static Biome biome(MapChunk chunk, BlockPos pos, int y) {
		return chunk.biome(pos.getX(), y, pos.getZ());
	}

	static int shade(int rgb, float light) {
		int r = Math.min(255, (int) ((rgb >> 16 & 255) * light));
		int g = Math.min(255, (int) ((rgb >> 8 & 255) * light));
		int b = Math.min(255, (int) ((rgb & 255) * light));
		return 0xFF000000 | r << 16 | g << 8 | b;
	}

	static int mix(int from, int to, float amount) {
		int r = (int) ((from >> 16 & 255) * (1 - amount) + (to >> 16 & 255) * amount);
		int g = (int) ((from >> 8 & 255) * (1 - amount) + (to >> 8 & 255) * amount);
		int b = (int) ((from & 255) * (1 - amount) + (to & 255) * amount);
		return 0xFF000000 | r << 16 | g << 8 | b;
	}
}
