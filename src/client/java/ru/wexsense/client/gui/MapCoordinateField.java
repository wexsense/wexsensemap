package ru.wexsense.client.gui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import ru.wexsense.client.render.WorldMapRenderer;

/** Uses Minecraft's editing and clipboard handling with the map's physical-pixel text renderer. */
final class MapCoordinateField extends EditBox {
    private int anchor;
    private float textX, textSize;
    private long cursorMoved;
    private boolean selecting;

    MapCoordinateField(Font font, Component title, String value) {
        super(font, 0, 0, 400, 1, title);
        setMaxLength(42);
        setValue(value);
        setFocused(true);
        setHighlightPos(0);
    }

    @Override public void insertText(String input) {
        if (input.chars().allMatch(c -> c >= '0' && c <= '9' || c == '-' || c == '+'
                || c == ' ' || c == ',' || c == ';')) super.insertText(input);
    }

    @Override public void setHighlightPos(int position) {
        super.setHighlightPos(position);
        anchor = Math.clamp(position, 0, getValue().length());
    }

    @Override public void setCursorPosition(int position) {
        super.setCursorPosition(position);
        cursorMoved = System.nanoTime();
    }

    void draw(GuiGraphicsExtractor gui, WorldMapRenderer renderer, float x, float top, float width, float height, float size) {
        String value = getValue();
        textX = x;
        float natural = renderer.textWidth(value, size);
        textSize = natural <= width ? size : size * width / natural;
        float textTop = top + (height - textSize * 1.14f) * .5f;
        int cursor = getCursorPosition();
        float cursorX = textX + renderer.textWidth(value.substring(0, cursor), textSize);
        if (anchor != cursor) {
            float selected = textX + renderer.textWidth(value.substring(0, anchor), textSize);
            renderer.plate(gui, Math.min(cursorX, selected) - 1, textTop - 1, Math.abs(cursorX - selected) + 2,
                    textSize * 1.18f + 2, 4, 0xff414954);
        }
        gui.nextStratum();
        renderer.text(gui, value.isEmpty() ? "X Y Z" : value, textX, textTop, textSize,
                value.isEmpty() ? 0xff969da6 : 0xfff3f4f6);
        if (anchor == cursor && (System.nanoTime() - cursorMoved) / 500_000_000L % 2 == 0) {
            int px = Math.round(cursorX + 1);
            gui.fill(px, Math.round(textTop + textSize * .11f), px + 1, Math.round(textTop + textSize), 0xffe3e8ee);
        }
    }

    void press(WorldMapRenderer renderer, double x, boolean extend, boolean doubleClick) {
        if (doubleClick) {
            moveCursorToEnd(false);
            setHighlightPos(0);
        } else moveCursorTo(indexAt(renderer, x), extend);
        selecting = true;
    }

    boolean drag(WorldMapRenderer renderer, double x) {
        if (!selecting) return false;
        moveCursorTo(indexAt(renderer, x), true);
        return true;
    }

    boolean release() {
        boolean previous = selecting;
        selecting = false;
        return previous;
    }

    private int indexAt(WorldMapRenderer renderer, double x) {
        String value = getValue();
        float left = textX;
        for (int i = 1; i <= value.length(); i++) {
            float right = textX + renderer.textWidth(value.substring(0, i), textSize);
            if (x < (left + right) * .5f) return i - 1;
            left = right;
        }
        return value.length();
    }
}
