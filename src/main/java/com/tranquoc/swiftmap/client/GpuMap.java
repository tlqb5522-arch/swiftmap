package com.tranquoc.swiftmap.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

// Một ảnh 512x512 trên card đồ họa, sửa được từng mảnh nhỏ. Chỉ ghi ở nhịp game, không ghi lúc đang vẽ.
final class GpuMap implements AutoCloseable {
	static final int SIZE = 512;
	private static final ByteBuffer BUFFER = ByteBuffer.allocateDirect(SIZE * SIZE * 4).order(ByteOrder.LITTLE_ENDIAN);
	// Màu nền chỗ chưa biết (ABGR), cùng màu với nền bản đồ lớn. Nền nằm ngay trong ảnh nên theo đúng hình tròn hay vuông.
	private static final int UNKNOWN = 0xFF181410;
	private static final int[] BLANK = new int[SIZE * SIZE];

	static {
		Arrays.fill(BLANK, UNKNOWN);
	}

	private final GpuTexture texture;
	private final GpuTextureView view;

	GpuMap(String name) {
		this(name, SIZE, SIZE);
	}

	GpuMap(String name, int width, int height) {
		texture = RenderSystem.getDevice().createTexture(name, GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING, GpuFormat.RGBA8_UNORM, width, height, 1, 1);
		view = RenderSystem.getDevice().createTextureView(texture);
	}

	void write(int[] pixels, int x, int y, int width, int height) {
		BUFFER.clear();
		BUFFER.asIntBuffer().put(pixels, 0, width * height);
		BUFFER.limit(width * height * 4);
		RenderSystem.getDevice().createCommandEncoder().writeToTexture(texture, BUFFER, 0, 0, x, y, width, height);
	}

	// Ghi một ảnh lớn từ góc trên bên trái, chia thành từng dải cho vừa bộ đệm.
	void write(int[] pixels, int width, int height) {
		int rows = SIZE * SIZE / width;
		for (int y = 0; y < height; y += rows) {
			int count = Math.min(rows, height - y);
			BUFFER.clear();
			BUFFER.asIntBuffer().put(pixels, y * width, width * count);
			BUFFER.limit(width * count * 4);
			RenderSystem.getDevice().createCommandEncoder().writeToTexture(texture, BUFFER, 0, 0, 0, y, width, count);
		}
	}

	// Như write đầu tiên, nhưng điểm trống thì tô màu nền thay vì để trong suốt.
	void writeOpaque(int[] pixels, int x, int y, int width, int height) {
		int[] filled = new int[width * height];
		for (int i = 0; i < filled.length; i++) {
			filled[i] = pixels[i] == 0 ? UNKNOWN : pixels[i];
		}
		write(filled, x, y, width, height);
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
