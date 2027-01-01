package com.tranquoc.swiftmap.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.tranquoc.swiftmap.client.mc.McHud;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class SwiftMapClient implements ClientModInitializer {
	public static final String MOD_ID = "swiftmap";
	static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	static KeyMapping mapKey;
	private static KeyMapping newKey;
	private static KeyMapping listKey;
	private static KeyMapping nearerKey;
	private static KeyMapping fartherKey;
	private static KeyMapping toggleKey;
	private static boolean dead;
	private static int ticks;

	@Override
	public void onInitializeClient() {
		MapConfig.load();
		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "main"));
		mapKey = key("map", InputConstants.KEY_M, category);
		newKey = key("new", InputConstants.KEY_N, category);
		listKey = key("list", InputConstants.KEY_U, category);
		nearerKey = key("nearer", InputConstants.KEY_RBRACKET, category);
		fartherKey = key("farther", InputConstants.KEY_LBRACKET, category);
		toggleKey = key("toggle", InputConstants.UNKNOWN.getValue(), category);
		Meteors.listen();
		Carts.listen();
		ClientChunkEvents.CHUNK_LOAD.register(MapSession::chunkLoaded);
		ClientTickEvents.END_CLIENT_TICK.register(SwiftMapClient::tick);
		ClientLifecycleEvents.CLIENT_STOPPING.register(minecraft -> MapSession.worker().close(5000));
		McHud.beforeChat(Identifier.fromNamespaceAndPath(MOD_ID, "waypoints"), WorldMarks::draw);
		McHud.beforeChat(Identifier.fromNamespaceAndPath(MOD_ID, "minimap"), Minimap::draw);
	}

	private static KeyMapping key(String name, int code, KeyMapping.Category category) {
		return KeyMappingHelper.registerKeyMapping(new KeyMapping("key.swiftmap." + name, code, category));
	}

	private static void tick(Minecraft minecraft) {
		MapSession.tick(minecraft);
		if (minecraft.player == null || minecraft.level == null) {
			dead = false;
			return;
		}
		if (++ticks % 5 == 0) {
			Dots.refresh(minecraft);
			TreasureMaps.refresh(minecraft);
			Meteors.visit(minecraft.player);
		}
		if (ticks % 20 == 0) {
			Carts.refresh(minecraft);
		}
		if (ticks % 40 == 0) {
			WaystonesLink.refresh(minecraft);
			CompanionLink.refresh(minecraft);
		}
		boolean nowDead = minecraft.player.isDeadOrDying();
		if (nowDead && !dead && MapConfig.current.deathPoint) {
			BlockPos pos = minecraft.player.blockPosition();
			Waypoints.died(Component.translatable("swiftmap.death_point").getString(), pos.getX(), pos.getY(), pos.getZ(), MapSession.dimension());
		}
		dead = nowDead;
		while (mapKey.consumeClick()) {
			minecraft.gui.setScreen(new WorldMapScreen());
		}
		while (newKey.consumeClick()) {
			minecraft.gui.setScreen(new WaypointEditScreen(null, newWaypoint(minecraft.player.blockPosition()), true));
		}
		while (listKey.consumeClick()) {
			minecraft.gui.setScreen(new WaypointListScreen(null));
		}
		zoom(nearerKey, -1);
		zoom(fartherKey, 1);
		while (toggleKey.consumeClick()) {
			MapConfig.current.minimap = !MapConfig.current.minimap;
			MapConfig.save();
		}
	}

	private static void zoom(KeyMapping key, int by) {
		while (key.consumeClick()) {
			MapConfig.current.radius = MapConfig.step(MapConfig.RADII, MapConfig.current.radius, by, false);
			MapConfig.save();
		}
	}

	static Waypoints.Waypoint newWaypoint(BlockPos pos) {
		return newWaypoint(pos.getX(), pos.getY(), pos.getZ());
	}

	static Waypoints.Waypoint newWaypoint(int x, int y, int z) {
		Waypoints.Waypoint point = new Waypoints.Waypoint();
		int number = Waypoints.all().size() + 1;
		point.name = Component.translatable("swiftmap.default_name", number).getString();
		point.x = x;
		point.y = y;
		point.z = z;
		point.dimension = MapSession.dimension();
		point.color = Waypoints.COLORS[number % Waypoints.COLORS.length];
		return point;
	}
}
