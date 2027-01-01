package com.tranquoc.swiftmap.client.mixin;

import com.tranquoc.swiftmap.client.MapConfig;
import net.minecraft.client.renderer.MapRenderer;
import net.minecraft.client.renderer.state.MapRenderState;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.saveddata.maps.MapDecoration;
import net.minecraft.world.level.saveddata.maps.MapDecorationType;
import net.minecraft.world.level.saveddata.maps.MapDecorationTypes;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Tấm bản đồ khám phá cầm trên tay: chấm đường thẳng từ chỗ mình tới đích, và khi đứng ngoài khung thì dấu của mình to, rõ hơn
// (game chỉ vẽ một chấm nhỏ xíu ở mép). Chỉ thêm dấu vào danh sách game sắp vẽ, không đổi cách vẽ.
@Mixin(MapRenderer.class)
abstract class MapRendererMixin {
	@Unique
	private static final Identifier swiftmap$HERE = Identifier.fromNamespaceAndPath("swiftmap", "here");
	@Unique
	private static final Identifier swiftmap$STEP = Identifier.fromNamespaceAndPath("swiftmap", "step");
	// Tọa độ trên bản đồ tính nửa điểm ảnh: 256 là hết bề rộng.
	@Unique
	private static final int swiftmap$GAP = 12;

	@Shadow
	@Final
	private TextureAtlas decorationSprites;

	@Inject(method = "extractRenderState", at = @At("TAIL"))
	private void swiftmap$wayToTarget(MapId id, MapItemSavedData data, MapRenderState state, CallbackInfo info) {
		if (!MapConfig.current.treasureMaps) {
			return;
		}
		MapDecoration me = null;
		boolean outside = false;
		MapDecoration target = null;
		for (MapDecoration mark : data.getDecorations()) {
			MapDecorationType type = mark.type().value();
			if (mark.type().is(MapDecorationTypes.PLAYER)) {
				me = mark;
				outside = false;
			} else if (me == null && (mark.type().is(MapDecorationTypes.PLAYER_OFF_MAP) || mark.type().is(MapDecorationTypes.PLAYER_OFF_LIMITS))) {
				me = mark;
				outside = true;
			} else if (type.showOnItemFrame() && !type.trackCount()) { // dấu đích của bản đồ khám phá, kể cả của mod khác
				target = mark;
			}
		}
		if (me == null || target == null) {
			return;
		}
		if (outside) {
			for (MapRenderState.MapDecorationRenderState drawn : state.decorations) {
				if (!drawn.renderOnFrame && drawn.x == me.x() && drawn.y == me.y()) {
					drawn.atlasSprite = decorationSprites.getSprite(swiftmap$HERE);
					drawn.rot = 0;
				}
			}
		}
		int dx = target.x() - me.x();
		int dy = target.y() - me.y();
		double length = Math.hypot(dx, dy);
		for (double at = swiftmap$GAP; at <= length - swiftmap$GAP; at += swiftmap$GAP) {
			MapRenderState.MapDecorationRenderState step = new MapRenderState.MapDecorationRenderState();
			step.atlasSprite = decorationSprites.getSprite(swiftmap$STEP);
			step.x = (byte) Math.round(me.x() + dx * at / length);
			step.y = (byte) Math.round(me.y() + dy * at / length);
			step.rot = 0;
			step.renderOnFrame = false;
			state.decorations.add(step);
		}
	}
}
