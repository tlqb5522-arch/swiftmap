package com.tranquoc.swiftmap.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

// Một ảnh 512x512 trên card đồ họa, sửa được từng mảnh nhỏ. Chỉ ghi ở nhịp game, không ghi lúc đang vẽ.
final class GpuMap implements AutoCloseable {
	static final int SIZE = 512;
	private static final ByteBuffer BUFFER = ByteBuffer.allocateDirect(SIZE * SIZE * 4).order(ByteOrder.LITTLE_ENDIAN);
	private static final int[] BLANK = new int[SIZE * SIZE];

	private final GpuTexture texture;
	private final GpuTextureView view;

	GpuMap(String name) {
		texture = RenderSystem.getDevice().createTexture(name, GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING, GpuFormat.RGBA8_UNORM, SIZE, SIZE, 1, 1);
		view = RenderSystem.getDevice().createTextureView(texture);
	}

	void write(int[] pixels, int x, int y, int width, int height) {
		BUFFER.clear();
		BUFFER.asIntBuffer().put(pixels, 0, width * height);
		BUFFER.limit(width * height * 4);
		RenderSystem.getDevice().createCommandEncoder().writeToTexture(texture, BUFFER, 0, 0, x, y, width, height);
	}

	void clear() {
		write(BLANK, 0, 0, SIZE, SIZE);
	}

	GpuTextureView view() {
		return view;
	}

	// Ảnh lặp vòng, nhờ vậy bản đồ nhỏ cuộn mãi mà không phải vẽ lại.
	static GpuSampler sampler(boolean smooth) {
		return RenderSystem.getSamplerCache().getRepeat(smooth ? FilterMode.LINEAR : FilterMode.NEAREST);
	}

	static GpuSampler edgeSampler(boolean smooth) {
		return RenderSystem.getSamplerCache().getClampToEdge(smooth ? FilterMode.LINEAR : FilterMode.NEAREST);
	}

	@Override
	public void close() {
		view.close();
		texture.close();
	}
}
