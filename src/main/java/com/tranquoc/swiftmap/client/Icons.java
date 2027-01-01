package com.tranquoc.swiftmap.client;

import com.tranquoc.swiftmap.client.mc.McDraw;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

// Các hình nhỏ 32x32 vẽ lên bản đồ, đặt theo tâm.
final class Icons {
	static final Identifier DOT = image("dot");
	static final Identifier ITEM = image("item");
	static final Identifier ARROW = image("arrow");
	static final Identifier WAYPOINT = image("waypoint");
	static final Identifier DEATH = image("death");
	static final Identifier WAYSTONE = image("waystone");
	static final Identifier HOME = image("home");
	static final Identifier METEOR = image("meteor");
	static final Identifier TARGET = image("target");
	static final Identifier CART = image("cart");
	static final Identifier HIGHER = image("higher");
	static final Identifier ROUND_FRAME = image("frame_round");
	static final Identifier SQUARE_FRAME = image("frame_square");

	// Trụ dịch chuyển chưa kích hoạt: cùng hình, ngả cam.
	static final int UNSEEN = 0xFFFFA63D;

	private Icons() {}

	private static Identifier image(String name) {
		return Identifier.fromNamespaceAndPath(SwiftMapClient.MOD_ID, "textures/gui/" + name + ".png");
	}

	static void draw(GuiGraphicsExtractor graphics, Identifier image, double x, double y, int size, double angle, int color) {
		graphics.pose().pushMatrix();
		graphics.pose().translate((float) x, (float) y);
		if (angle != 0) {
			graphics.pose().rotate((float) angle);
		}
		McDraw.image(graphics, image, -size / 2, -size / 2, size, 32, color);
		graphics.pose().popMatrix();
	}

	static void draw(GuiGraphicsExtractor graphics, Dots.Dot dot, double x, double y, int color) {
		draw(graphics, dot.item() ? ITEM : DOT, x, y, dot.named() || dot.item() ? 7 : 5, 0, color);
	}

	// Xe mỏ có rương, kèm mũi tên nhỏ nếu nằm ở tầng trên hoặc tầng dưới mình.
	static void cart(GuiGraphicsExtractor graphics, double x, double y, int size, double above) {
		draw(graphics, CART, x, y, size, 0, -1);
		if (Math.abs(above) >= 3) {
			draw(graphics, HIGHER, x + size / 2.0 + 1, y, size / 2 + 1, above > 0 ? 0 : Math.PI, -1);
		}
	}

	static void draw(GuiGraphicsExtractor graphics, Waypoints.Waypoint point, double x, double y, int size) {
		draw(graphics, point.death ? DEATH : WAYPOINT, x, y, size, 0, 0xFF000000 | point.color);
	}
}
