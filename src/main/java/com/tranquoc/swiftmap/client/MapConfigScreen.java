package com.tranquoc.swiftmap.client;

import com.tranquoc.swiftmap.client.mc.McScreen;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

// Cài đặt; bấm là đổi ngay.
final class MapConfigScreen extends McScreen {
	private final Screen parent;
	private int count;

	MapConfigScreen(Screen parent) {
		super(Component.translatable("swiftmap.settings"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		MapConfig config = MapConfig.current;
		count = 0;
		toggle("minimap", () -> config.minimap, on -> config.minimap = on);
		choice("shape", () -> Component.translatable(config.round ? "swiftmap.round" : "swiftmap.square"), () -> config.round = !config.round);
		toggle("rotate", () -> config.rotate, on -> config.rotate = on);
		choice("corner", () -> Component.translatable("swiftmap.corner." + config.corner), () -> config.corner = (config.corner + 1) % 4);
		choice("size", () -> Component.literal(Integer.toString(config.size)), () -> config.size = MapConfig.step(MapConfig.SIZES, config.size, 1, true));
		choice("radius", () -> Component.translatable("swiftmap.blocks", config.radius), () -> config.radius = MapConfig.step(MapConfig.RADII, config.radius, 1, true));
		toggle("coordinates", () -> config.coordinates, on -> config.coordinates = on);
		toggle("biome", () -> config.biome, on -> config.biome = on);
		toggle("season", () -> config.season, on -> config.season = on);
		toggle("season_colors", () -> config.seasonColors, on -> config.seasonColors = on);
		toggle("caves", () -> config.caves, on -> config.caves = on);
		toggle("players", () -> config.players, on -> config.players = on);
		toggle("companions", () -> config.companions, on -> config.companions = on);
		toggle("hostiles", () -> config.hostiles, on -> config.hostiles = on);
		toggle("animals", () -> config.animals, on -> config.animals = on);
		toggle("items", () -> config.items, on -> config.items = on);
		toggle("names", () -> config.namesOnTab, on -> config.namesOnTab = on);
		toggle("waystones", () -> config.waystones, on -> config.waystones = on);
		toggle("unseen_waystones", () -> config.unseenWaystones, on -> config.unseenWaystones = on);
		toggle("meteors", () -> config.meteors, on -> config.meteors = on);
		choice("structures", () -> Component.translatable("swiftmap.structures." + config.structures), () -> config.structures = (config.structures + 1) % 3);
		toggle("treasure_maps", () -> config.treasureMaps, on -> config.treasureMaps = on);
		toggle("carts", () -> config.carts, on -> config.carts = on);
		toggle("in_world", () -> config.waypointsInWorld, on -> config.waypointsInWorld = on);
		toggle("death", () -> config.deathPoint, on -> config.deathPoint = on);
		addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, pressed -> onClose()).bounds(width / 2 - 75, height - 26, 150, 20).build());
	}

	private void toggle(String key, BooleanSupplier get, Consumer<Boolean> set) {
		choice(key, () -> get.getAsBoolean() ? CommonComponents.OPTION_ON : CommonComponents.OPTION_OFF, () -> set.accept(!get.getAsBoolean()));
	}

	private void choice(String key, Supplier<Component> value, Runnable change) {
		int column = Math.min(180, width / 2 - 6);
		int step = Math.min(24, (height - 58) / 13);
		int x = width / 2 + (count % 2 == 0 ? -column - 2 : 2);
		int y = 26 + count / 2 * step;
		count++;
		Supplier<Component> label = () -> Component.translatable("options.generic_value", Component.translatable("swiftmap.option." + key), value.get());
		addRenderableWidget(Button.builder(label.get(), pressed -> {
			change.run();
			pressed.setMessage(label.get());
		}).bounds(x, y, column, Math.min(20, step - 1)).build());
	}

	@Override
	protected void draw(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		graphics.centeredText(font, title, width / 2, 10, 0xFFFFFFFF);
	}

	@Override
	public void onClose() {
		MapConfig.save();
		minecraft.gui.setScreen(parent);
	}
}
