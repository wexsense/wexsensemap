package ru.wexsense.client.mixin;

import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundPlayerCombatKillPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.wexsense.client.WexSenseClient;

@Mixin(ClientPacketListener.class)
abstract class ClientPacketListenerMixin {
    @Inject(method = "handlePlayerCombatKill", at = @At(value = "INVOKE", target = "Lnet/minecraft/network/protocol/game/ClientboundPlayerCombatKillPacket;playerId()I"))
    private void wexsense$rememberDeath(ClientboundPlayerCombatKillPacket packet, CallbackInfo callback) {
        // This point follows vanilla's packet thread check, but precedes immediate respawn.
        WexSenseClient.recordDeath(packet.playerId(), packet.message());
    }
}
