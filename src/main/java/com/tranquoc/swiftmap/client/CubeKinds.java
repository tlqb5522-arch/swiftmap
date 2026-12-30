package com.tranquoc.swiftmap.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.tranquoc.swiftmap.client.mixin.SpriteContentsAccessor;
import com.tranquoc.swiftmap.core.SeasonColors;
import com.tranquoc.swiftmap.core.cube.CubeKind;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockTintSource;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;

// Dựng CubeKind từ mô hình và ảnh khối đang dùng (kể cả gói tài nguyên, khối của mod). Chạy ở luồng nền, mỗi trạng thái khối một lần.
final class CubeKinds implements Function<BlockState, @Nullable CubeKind> {
	private static final int LEAST_ALPHA = 90;

	private final ConcurrentHashMap<BlockState, Optional<CubeKind>> known = new ConcurrentHashMap<>();

	@Override
	public @Nullable CubeKind apply(BlockState state) {
		return state.isAir() ? null : known.computeIfAbsent(state, one -> Optional.ofNullable(make(one))).orElse(null);
	}

	private static @Nullable CubeKind make(BlockState state) {
		boolean water = state.getFluidState().is(FluidTags.WATER);
		if (state.getBlock() instanceof LiquidBlock) {
			return water ? water(state) : new CubeKind(state, false, null, lava(state), 0, 0, 0, false, false);
		}
		try {
			if (state.getRenderShape() == RenderShape.INVISIBLE) {
				return water ? water(state) : null;
			}
			VoxelShape shape = state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
			boolean full = !shape.isEmpty() && Block.isShapeFullBlock(shape);
			if (!full && (shape.isEmpty() || shape.max(Direction.Axis.Y) - shape.min(Direction.Axis.Y) > 0.2 && state.getLightEmission() == 0
					&& state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty())) {
				// Cỏ, hoa, rong: bỏ qua cho dễ nhìn.
				return water ? water(state) : null;
			}
			return look(state, full ? null : boxes(shape));
		} catch (Exception | LinkageError problem) {
			// Khối của mod tính hình dạng theo thế giới thật thì đành tô một màu.
			return new CubeKind(state, false, null, CubeKind.plain(mapColor(state)), 0, 0, 0, false, false);
		}
	}

	private static CubeKind water(BlockState state) {
		return new CubeKind(state, true, null, CubeKind.plain(0x3F76E4), 0, 0, 0, false, false);
	}

	private static int[][] lava(BlockState state) {
		int[] face = new int[CubeKind.TEXELS];
		try {
			TextureAtlasSprite sprite = Minecraft.getInstance().getModelManager().getFluidStateModelSet().get(state.getFluidState()).stillMaterial().sprite();
			for (int i = 0; i < 256; i++) {
				face[i] = 0x80000000 | sample(sprite, ((i & 15) + 0.5f) / 16, ((i >> 4) + 0.5f) / 16) & 0xFFFFFF;
			}
		} catch (Exception | LinkageError problem) {
			return CubeKind.plain(0xD9661C);
		}
		CubeKind.shrink(face);
		return new int[][] {face, face, face, face, face, face};
	}

	private static int mapColor(BlockState state) {
		try {
			int color = state.getMapColor(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).col;
			return color == 0 ? 0x808080 : color;
		} catch (Exception | LinkageError problem) {
			return 0x808080;
		}
	}

	private static float[] boxes(VoxelShape shape) {
		List<AABB> all = shape.toAabbs();
		// Hình quá vụn thì lấy một hộp bao quanh.
		if (all.size() > 10) {
			all = List.of(shape.bounds());
		}
		float[] boxes = new float[all.size() * 6];
		for (int i = 0; i < all.size(); i++) {
			AABB box = all.get(i);
			double[] ends = {box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ};
			for (int k = 0; k < 6; k++) {
				boxes[i * 6 + k] = (float) Math.clamp(ends[k], 0, 1);
			}
		}
		return boxes;
	}

	private static CubeKind look(BlockState state, float @Nullable [] boxes) {
		BlockStateModel model = Minecraft.getInstance().getModelManager().getBlockStateModelSet().get(state);
		List<BlockStateModelPart> parts = new ArrayList<>();
		model.collectParts(RandomSource.create(42), parts);
		List<BakedQuad> quads = new ArrayList<>();
		for (BlockStateModelPart part : parts) {
			quads.addAll(part.getQuads(null));
			for (Direction side : Direction.values()) {
				quads.addAll(part.getQuads(side));
			}
		}
		int tintIndex = -1;
		for (BakedQuad quad : quads) {
			tintIndex = Math.max(tintIndex, quad.materialInfo().tintIndex());
		}
		TextureAtlasSprite particle = model.particleMaterial().sprite();
		int[][] faces = new int[6][];
		for (Direction side : Direction.values()) {
			faces[side.ordinal()] = face(quads, side, particle, mapColor(state), boxes != null);
		}
		Block block = state.getBlock();
		int kind = 0;
		int color = -1;
		if (tintIndex >= 0) {
			int[] found = tint(state, tintIndex);
			kind = found[0];
			color = found[1];
		}
		int season = kind == CubeKind.TINT_GRASS ? SeasonColors.GRASS : SeasonColors.leafKind(block);
		if (season == SeasonColors.BIRCH || season == SeasonColors.SPRUCE) {
			kind = CubeKind.TINT_FIXED;
			color = season == SeasonColors.BIRCH ? 0x80A755 : 0x619961;
		} else if (season != SeasonColors.PLAIN && season != SeasonColors.GRASS) {
			kind = CubeKind.TINT_FOLIAGE;
		}
		return new CubeKind(state, false, boxes, faces, kind, color, season, block instanceof LeavesBlock, state.is(BlockTags.LOGS));
	}

	// Hỏi màu nhuộm của game bằng một thế giới giả: trả về số riêng cho từng loại màu quần xã là biết khối dùng loại nào.
	private static int[] tint(BlockState state, int index) {
		if (state.is(Blocks.GRASS_BLOCK)) {
			return new int[] {CubeKind.TINT_GRASS, -1};
		}
		BlockTintSource source = Minecraft.getInstance().getBlockColors().getTintSource(state, index);
		if (source == null) {
			return new int[] {CubeKind.TINT_NONE, -1};
		}
		int plain = source.colorInWorld(state, new Asked(false), BlockPos.ZERO) & 0xFFFFFF;
		int marked = source.colorInWorld(state, new Asked(true), BlockPos.ZERO) & 0xFFFFFF;
		if (plain == marked) {
			return new int[] {CubeKind.TINT_FIXED, plain};
		}
		return new int[] {marked >= CubeKind.TINT_GRASS && marked <= CubeKind.TINT_WATER ? marked : CubeKind.TINT_FOLIAGE, -1};
	}

	private record Asked(boolean marks) implements BlockAndTintGetter {
		@Override
		public int getBlockTint(BlockPos pos, ColorResolver color) {
			return !marks ? 0xFFFFFF : color == BiomeColors.GRASS_COLOR_RESOLVER ? CubeKind.TINT_GRASS : color == BiomeColors.WATER_COLOR_RESOLVER ? CubeKind.TINT_WATER
					: color == BiomeColors.DRY_FOLIAGE_COLOR_RESOLVER ? CubeKind.TINT_DRY : CubeKind.TINT_FOLIAGE;
		}

		@Override
		public CardinalLighting cardinalLighting() {
			return CardinalLighting.DEFAULT;
		}

		@Override
		public LevelLightEngine getLightEngine() {
			return LevelLightEngine.EMPTY;
		}

		@Override
		public @Nullable BlockEntity getBlockEntity(BlockPos pos) {
			return null;
		}

		@Override
		public BlockState getBlockState(BlockPos pos) {
			return Blocks.AIR.defaultBlockState();
		}

		@Override
		public FluidState getFluidState(BlockPos pos) {
			return Blocks.AIR.defaultBlockState().getFluidState();
		}

		@Override
		public int getHeight() {
			return 0;
		}

		@Override
		public int getMinY() {
			return 0;
		}
	}

	// Chiếu các mảnh của mô hình lên một mặt 16x16; mảnh ở ngoài che mảnh ở trong, mảnh cùng chỗ thì chồng lên (cỏ phủ mặt bên).
	private static int[] face(List<BakedQuad> quads, Direction side, TextureAtlasSprite particle, int fallback, boolean open) {
		int[] face = new int[CubeKind.TEXELS];
		float[] depth = new float[256];
		Arrays.fill(depth, Float.NEGATIVE_INFINITY);
		int axis = side.getAxis().ordinal();
		int uAxis = axis == 0 ? 2 : 0;
		int vAxis = axis == 1 ? 2 : 1;
		int sign = side.getAxisDirection().getStep();
		for (BakedQuad quad : quads) {
			Vector3fc a = quad.position0();
			Vector3fc b = quad.position1();
			Vector3fc d = quad.position3();
			if (quad.direction() != side || Math.abs(a.get(axis) - b.get(axis)) > 1e-3 || Math.abs(a.get(axis) - d.get(axis)) > 1e-3) {
				continue;
			}
			float bu = b.get(uAxis) - a.get(uAxis);
			float bv = b.get(vAxis) - a.get(vAxis);
			float du = d.get(uAxis) - a.get(uAxis);
			float dv = d.get(vAxis) - a.get(vAxis);
			float area = bu * dv - bv * du;
			if (Math.abs(area) < 1e-6) {
				continue;
			}
			float at = a.get(axis) * sign;
			TextureAtlasSprite sprite = quad.materialInfo().sprite();
			float spriteU = sprite.getU0();
			float spriteV = sprite.getV0();
			float wide = sprite.getU1() - spriteU;
			float tall = sprite.getV1() - spriteV;
			float u0 = (UVPair.unpackU(quad.packedUV0()) - spriteU) / wide;
			float v0 = (UVPair.unpackV(quad.packedUV0()) - spriteV) / tall;
			float u1 = (UVPair.unpackU(quad.packedUV1()) - spriteU) / wide - u0;
			float v1 = (UVPair.unpackV(quad.packedUV1()) - spriteV) / tall - v0;
			float u3 = (UVPair.unpackU(quad.packedUV3()) - spriteU) / wide - u0;
			float v3 = (UVPair.unpackV(quad.packedUV3()) - spriteV) / tall - v0;
			int weight = quad.materialInfo().tintIndex() >= 0 ? 127 : 0;
			for (int i = 0; i < 256; i++) {
				float pu = ((i & 15) + 0.5f) / 16 - a.get(uAxis);
				float pv = ((i >> 4) + 0.5f) / 16;
				pv = (axis == 1 ? pv : 1 - pv) - a.get(vAxis);
				float s = (pu * dv - pv * du) / area;
				float t = (bu * pv - bv * pu) / area;
				if (s < 0 || t < 0 || s > 1 || t > 1 || at < depth[i] - 1e-3) {
					continue;
				}
				int color = sample(sprite, u0 + s * u1 + t * u3, v0 + s * v1 + t * v3);
				boolean shown = color >>> 24 >= LEAST_ALPHA;
				if (at > depth[i] + 1e-3) {
					face[i] = 0;
					depth[i] = at;
				}
				if (shown) {
					face[i] = (0x80 | weight) << 24 | color & 0xFFFFFF;
				}
			}
		}
		boolean bare = true;
		for (float one : depth) {
			bare &= one == Float.NEGATIVE_INFINITY;
		}
		for (int i = 0; i < 256; i++) {
			// Chỗ mô hình không có mảnh nào (rương, khối mô hình nghiêng): lấy ảnh mảnh vỡ của khối. Khe hở của hàng rào thì để hở.
			if (depth[i] == Float.NEGATIVE_INFINITY && (bare || !open)) {
				int color = sample(particle, ((i & 15) + 0.5f) / 16, ((i >> 4) + 0.5f) / 16);
				face[i] = 0x80000000 | (color >>> 24 >= LEAST_ALPHA ? color : fallback) & 0xFFFFFF;
			}
		}
		CubeKind.shrink(face);
		return face;
	}

	// Điểm (u, v) từ 0 tới 1 trong khung đầu của ảnh, trả về ARGB.
	private static int sample(TextureAtlasSprite sprite, float u, float v) {
		NativeImage image = ((SpriteContentsAccessor) sprite.contents()).swiftmap$image();
		int x = Math.clamp((int) (u * sprite.contents().width()), 0, sprite.contents().width() - 1);
		int y = Math.clamp((int) (v * sprite.contents().height()), 0, sprite.contents().height() - 1);
		return image.getPixel(x, y);
	}
}
