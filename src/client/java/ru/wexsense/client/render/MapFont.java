package ru.wexsense.client.render;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import ru.wexsense.client.WexSenseClient;

public final class MapFont {
    private static final Style REGULAR = Style.EMPTY.withFont(new FontDescription.Resource(WexSenseClient.id("inter_regular")));
    private static final Style BOLD = Style.EMPTY.withFont(new FontDescription.Resource(WexSenseClient.id("inter_bold")));

    private MapFont() { }

    public static Component regular(String text) { return Component.literal(text).setStyle(REGULAR); }
    public static Component bold(String text) { return Component.literal(text).setStyle(BOLD); }

    static Component regular(MutableComponent text) { return text.setStyle(REGULAR); }
    static Component bold(MutableComponent text) { return text.setStyle(BOLD); }
}
