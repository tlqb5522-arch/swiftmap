package com.tranquoc.swiftmap.core;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

// Chỗ này có phải trong hang không, và hang không có quần xã riêng thì gọi là gì.
public final class CaveNames {
	// Phải có khối che ở cao hơn nền ít nhất chừng này mới tính là trong hang.
	public static final int ROOM = 2;

	private CaveNames() {}

	// Phía trên nền (x, y, z) có đất đá che không. Tán lá không tính.
	public static boolean covered(MapChunk chunk, int x, int y, int z) {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(x, 0, z);
		for (int top = chunk.surface(x & 15, z & 15); top >= y + ROOM; top--) {
			BlockState state = chunk.blocks().getBlockState(pos.setY(top));
			if (!state.isAir() && !(state.getBlock() instanceof LeavesBlock)
					&& (!state.getFluidState().isEmpty() || !state.getCollisionShape(chunk.blocks(), pos).isEmpty())) {
				return true;
			}
		}
		return false;
	}

	public static String plain(int y) {
		return y < 0 ? "swiftmap.cave.deep" : "swiftmap.cave";
	}
}
