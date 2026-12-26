package com.tranquoc.swiftmap.client.mc;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

// Chỗ khác nhau giữa 26.3 và 26.4 (mỗi nhánh giữ bản riêng, xem .gitattributes).
public abstract class McScreen extends Screen {
	protected McScreen(Component title) {
		super(title);
	}

	// Vẽ dưới các nút.
	protected abstract void draw(GuiGraphicsExtractor graphics, int mouseX, int mouseY);

	// Vẽ đè lên các nút.
	protected void drawOver(GuiGraphicsExtractor graphics) {}

	@Override
	public final void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		draw(graphics, mouseX, mouseY);
		super.extractRenderState(graphics, mouseX, mouseY, delta);
		drawOver(graphics);
	}
}
