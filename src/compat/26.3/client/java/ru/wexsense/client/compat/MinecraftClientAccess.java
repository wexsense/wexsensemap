package ru.wexsense.client.compat;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.state.BlockState;

public final class MinecraftClientAccess {
    private MinecraftClientAccess() { }

    public static Screen screen(Minecraft client) {
        return client.gui.screen();
    }

    public static void showOverlay(Minecraft client, Component message) {
        client.gui.hud.setOverlayMessage(message, false);
    }

    public static boolean blocksMotion(BlockState state) {
        return state.is(BlockTags.BLOCKS_MOTION_IN_HEIGHTMAP);
    }
}
