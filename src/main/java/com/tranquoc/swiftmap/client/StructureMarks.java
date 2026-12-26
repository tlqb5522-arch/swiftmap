package com.tranquoc.swiftmap.client;

import com.tranquoc.swiftmap.core.Structures;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;

// Ký hiệu công trình trên bản đồ lớn: hình vật phẩm tiêu biểu trên nền tròn. Tên theo loại, công trình lạ của mod khác thì lấy từ id.
final class StructureMarks {
	private record Kind(String word, Item item) {}

	// Xét lần lượt, nên từ dài và riêng đứng trước từ chung.
	private static final List<Kind> KINDS = List.of(
			new Kind("stronghold", Items.ENDER_EYE),
			new Kind("ancient_city", Items.ECHO_SHARD),
			new Kind("trial_chambers", Items.TRIAL_KEY),
			new Kind("trail_ruins", Items.BRUSH),
			new Kind("village", Items.BELL),
			new Kind("outpost", Items.CROSSBOW),
			new Kind("mansion", Items.TOTEM_OF_UNDYING),
			new Kind("monument", Items.PRISMARINE_SHARD),
			new Kind("shipwreck", Items.OAK_BOAT),
			new Kind("ruined_portal", Items.CRYING_OBSIDIAN),
			new Kind("fortress", Items.BLAZE_ROD),
			new Kind("bastion", Items.GILDED_BLACKSTONE),
			new Kind("end_city", Items.SHULKER_SHELL),
			new Kind("city", Items.BRICKS),
			new Kind("pyramid", Items.CHISELED_SANDSTONE),
			new Kind("temple", Items.MOSSY_COBBLESTONE),
			new Kind("igloo", Items.SNOW_BLOCK),
			new Kind("witch_hut", Items.CAULDRON),
			new Kind("swamp_hut", Items.CAULDRON),
			new Kind("camp", Items.CAMPFIRE),
			new Kind("ruin", Items.MOSSY_STONE_BRICKS));

	record Look(ItemStack icon, Component name, boolean common) {}

	private static final Map<Identifier, Look> LOOKS = new HashMap<>();
	private static final Map<ResourceKey<Level>, Structures> FOUND = new HashMap<>();

	private StructureMarks() {}

	// Mở bản đồ lớn hoặc đổi chiều, đổi tầng. null khi chơi mạng.
	static void search(ResourceKey<Level> dimension, int blockX, int blockZ) {
		ServerLevel server = MapSession.saved(dimension);
		stop();
		if (server == null || MapConfig.current.structures == 0) {
			return;
		}
		Structures found = FOUND.get(dimension);
		if (found == null || found.level() != server) { // thế giới khác
			found = new Structures(server);
			FOUND.put(dimension, found);
		}
		found.search(MapSession.worker(), blockX, blockZ);
	}

	static void stop() {
		FOUND.values().forEach(Structures::stop);
	}

	static void leave() {
		stop();
		FOUND.clear();
	}

	static List<Structures.Found> shown(@Nullable ResourceKey<Level> dimension) {
		int mode = MapConfig.current.structures;
		Structures found = mode == 0 ? null : FOUND.get(dimension);
		return found == null ? List.of() : found.found();
	}

	static boolean hidden(Structures.Found place) {
		return place.buried() && MapConfig.current.structures == 1;
	}

	static Look look(Identifier id) {
		return LOOKS.computeIfAbsent(id, key -> {
			for (Kind kind : KINDS) {
				// Trại, tàn tích của mod trang trí thì có tên riêng.
				if (key.getPath().contains(kind.word()) && !key.getNamespace().startsWith("formations")) {
					return new Look(new ItemStack(kind.item()), Component.translatable("swiftmap.structure." + kind.word()), false);
				}
			}
			String[] words = key.getPath().substring(key.getPath().lastIndexOf('/') + 1).split("_");
			StringBuilder name = new StringBuilder();
			for (String word : words) {
				if (!word.isEmpty()) {
					name.append(name.isEmpty() ? "" : " ").append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
				}
			}
			return new Look(new ItemStack(Items.FILLED_MAP), Component.translatableWithFallback("swiftmap.structure." + key.toLanguageKey(), name.toString()), true);
		});
	}

	static void draw(GuiGraphicsExtractor graphics, Look look, double x, double y, boolean big) {
		float scale = look.common() ? 0.5f : big ? 0.8f : 0.65f;
		Icons.draw(graphics, Icons.DOT, x, y, Math.round(20 * scale) & ~1, 0, 0xC8202830);
		graphics.pose().pushMatrix();
		graphics.pose().translate((float) x, (float) y);
		graphics.pose().scale(scale * 0.8f, scale * 0.8f);
		graphics.item(look.icon(), -8, -8);
		graphics.pose().popMatrix();
	}
}
