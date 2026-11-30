package ru.wexsense.client.mixin;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.wexsense.client.WexSenseClient;

@Mixin(ClientLevel.class)
abstract class ClientLevelMixin {
    @Inject(method = "setBlocksDirty", at = @At("HEAD"))
    private void wexsense$invalidateTerrain(BlockPos pos, BlockState before, BlockState after, CallbackInfo callback) {
        var terrain = WexSenseClient.terrain();
        if (terrain != null) terrain.dirtyBlock((ClientLevel) (Object) this, pos);
    }
}
