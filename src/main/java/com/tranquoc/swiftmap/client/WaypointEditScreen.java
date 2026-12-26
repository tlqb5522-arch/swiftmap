package com.tranquoc.swiftmap.client;

import com.tranquoc.swiftmap.client.mc.McScreen;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

final class WaypointEditScreen extends McScreen {
	private final Screen parent;
	private final Waypoints.Waypoint point;
	private final boolean fresh;
	private EditBox name;
	private final EditBox[] numbers = new EditBox[3];
	private int color;
	private Button done;

	WaypointEditScreen(Screen parent, Waypoints.Waypoint point, boolean fresh) {
		super(Component.translatable(fresh ? "swiftmap.new" : "swiftmap.edit"));
		this.parent = parent;
		this.point = point;
		this.fresh = fresh;
		color = point.color;
	}

	@Override
	protected void init() {
		int x = width / 2 - 100;
		int y = height / 2 - 60;
		String oldName = name == null ? point.name : name.getValue();
		name = new EditBox(font, x, y + 12, 200, 20, Component.translatable("swiftmap.name"));
		name.setMaxLength(48);
		name.setValue(oldName);
		addRenderableWidget(name);
		int[] values = {point.x, point.y, point.z};
		for (int i = 0; i < 3; i++) {
			String old = numbers[i] == null ? Integer.toString(values[i]) : numbers[i].getValue();
			numbers[i] = new EditBox(font, x + i * 68, y + 50, 64, 20, Component.literal("XYZ".substring(i, i + 1)));
			numbers[i].setMaxLength(9);
			numbers[i].setValue(old);
			numbers[i].setResponder(text -> check());
			addRenderableWidget(numbers[i]);
		}
		for (int i = 0; i < Waypoints.COLORS.length; i++) {
			int choice = Waypoints.COLORS[i];
			Button button = Button.builder(Component.empty(), pressed -> color = choice).bounds(x + i * 22 + 2, y + 78, 20, 20).build();
			addRenderableWidget(button);
		}
		done = addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, pressed -> finish()).bounds(x, y + 108, 98, 20).build());
		addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL, pressed -> onClose()).bounds(x + 102, y + 108, 98, 20).build());
		setInitialFocus(name);
		check();
	}

	private void check() {
		boolean good = true;
		for (EditBox box : numbers) {
			good &= box != null && box.getValue().matches("-?\\d{1,8}");
		}
		if (done != null) {
			done.active = good;
		}
	}

	private void finish() {
		point.name = name.getValue().isBlank() ? point.name : name.getValue().strip();
		point.x = Integer.parseInt(numbers[0].getValue());
		point.y = Integer.parseInt(numbers[1].getValue());
		point.z = Integer.parseInt(numbers[2].getValue());
		point.color = color;
		if (fresh) {
			Waypoints.all().add(point);
		}
		Waypoints.save();
		onClose();
	}

	@Override
	protected void draw(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		int x = width / 2 - 100;
		int y = height / 2 - 60;
		graphics.centeredText(font, title, width / 2, y - 14, 0xFFFFFFFF);
		graphics.text(font, Component.translatable("swiftmap.name"), x, y + 2, 0xFFAAAAAA);
		for (int i = 0; i < 3; i++) {
			graphics.text(font, "XYZ".substring(i, i + 1), x + i * 68, y + 40, 0xFFAAAAAA);
		}
	}

	// Ô màu vẽ đè lên nút, nên phải vẽ sau.
	@Override
	protected void drawOver(GuiGraphicsExtractor graphics) {
		graphics.nextStratum();
		int x = width / 2 - 100;
		int y = height / 2 - 60;
		for (int i = 0; i < Waypoints.COLORS.length; i++) {
			int left = x + i * 22 + 2;
			if (Waypoints.COLORS[i] == color) {
				graphics.fill(left - 1, y + 77, left + 21, y + 99, 0xFFFFFFFF);
			}
			graphics.fill(left + 3, y + 81, left + 17, y + 95, 0xFF000000 | Waypoints.COLORS[i]);
		}
	}

	@Override
	public void onClose() {
		minecraft.gui.setScreen(parent);
	}
}
