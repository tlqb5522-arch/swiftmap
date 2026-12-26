package com.tranquoc.swiftmap.core;

import java.nio.file.Path;

// Một lớp bản đồ: mặt đất của một chiều không gian, một tầng Nether, hoặc một tầng hang ở nơi có bầu trời.
// top: quét từ độ cao này xuống (ChunkScanner.SURFACE = từ mặt đất). lowest: phải gặp khoảng trống trước độ cao này, không thì để trống.
public record Layer(Path folder, int top, int lowest) {
	public static final int HEIGHT = 32;

	public static Layer surface(Path dimension) {
		return new Layer(dimension, ChunkScanner.SURFACE, Integer.MIN_VALUE);
	}

	public static Layer nether(Path dimension, int number) {
		return new Layer(dimension.resolve("layer" + number), number * HEIGHT + HEIGHT + 2, Integer.MIN_VALUE);
	}

	public static Layer cave(Path dimension, int number) {
		return new Layer(dimension.resolve("cave" + number), number * HEIGHT + HEIGHT + 2, number * HEIGHT - 2);
	}
}
