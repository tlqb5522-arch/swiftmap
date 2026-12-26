package com.tranquoc.swiftmap.client.mixin;

import com.tranquoc.swiftmap.client.MapSession;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientLevel.class)
public abstract class ClientLevelMixin {
	@Inject(method = "sendBlockUpdated", at = @At("TAIL"))
	private void swiftmap$blockChanged(BlockPos pos, BlockState old, BlockState current, int flags, CallbackInfo info) {
		MapSession.blockChanged((ClientLevel) (Object) this, pos);
	}
}
