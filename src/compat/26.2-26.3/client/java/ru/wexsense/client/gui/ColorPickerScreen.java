package ru.wexsense.client.gui;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.cursor.CursorTypes;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import com.mojang.blaze3d.platform.InputConstants;

import java.awt.Color;
import java.util.HexFormat;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.regex.Pattern;

import static ru.wexsense.client.gui.MenuScreen.CONTROL_HEIGHT;
import static ru.wexsense.client.gui.MenuScreen.GAP;
import static ru.wexsense.client.gui.MenuScreen.text;

/** A reusable HSV picker. The supplied RGB draft is only changed when Done is pressed. */
final class ColorPickerScreen extends Screen {
    private static final int RGB_MASK = 0xFFFFFF;
    private static final int TEXTURE_SIZE = 192;
    private static final int SLIDER_WIDTH = 16;
    private static final int SLIDER_GAP = 2 * GAP;
    private static final Identifier WHEEL_TEXTURE = Identifier.fromNamespaceAndPath("wexsensemap", "dynamic/color_picker_wheel");
    private static final Component TITLE = text("color_picker.title");
    private static final Component WHEEL_LABEL = text("color_picker.wheel");
    private static final Component HEX_LABEL = text("color_picker.hex");
    private static final Component INVALID_HEX = text("color_picker.invalid_hex");
    private static final Pattern HEX_COLOR = Pattern.compile("#?[0-9a-fA-F]{6}");
    private static final HexFormat HEX_FORMAT = HexFormat.of().withUpperCase();

    private final Screen parent;
    private final IntConsumer acceptColor;
    private float hue, saturation, brightness;
    private int selectedRgb, top;
    private String hexInput;
    private Wheel wheel;
    private EditBox hex;
    private Button done;

    ColorPickerScreen(Screen parent, int initialRgb, IntConsumer acceptColor) {
        super(TITLE);
        this.parent = parent;
        this.acceptColor = acceptColor;
        selectRgb(initialRgb & RGB_MASK);
        hexInput = formatHex(selectedRgb);
    }

    @Override
    public void added() {
        double radius = TEXTURE_SIZE / 2.0;
        NativeImage image = new NativeImage(TEXTURE_SIZE, TEXTURE_SIZE, false);
        // Hue is angle and saturation is distance from center. Draw at full value so the
        // wheel stays usable even when the selected brightness is zero.
        for (int y = 0; y < TEXTURE_SIZE; y++) {
            for (int x = 0; x < TEXTURE_SIZE; x++) {
                double dx = x + .5 - radius, dy = y + .5 - radius;
                double distance = Math.hypot(dx, dy);
                int alpha = (int) Math.round(255 * Math.clamp(radius + .5 - distance, 0, 1));
                int rgb = Color.HSBtoRGB(hueAt(dx, dy), (float) Math.min(1, distance / radius), 1) & RGB_MASK;
                image.setPixel(x, y, alpha << 24 | rgb);
            }
        }
        minecraft.getTextureManager().register(WHEEL_TEXTURE, new DynamicTexture(() -> "WexSense color wheel", image));
    }

    @Override
    public void removed() {
        minecraft.getTextureManager().release(WHEEL_TEXTURE);
    }

    @Override
    protected void init() {
        setDragging(false);
        int columnWidth = Math.max(2 * GAP + 2, Math.min(196, width - 16));
        int diameter = Math.max(1, Math.min(144, Math.min(columnWidth - SLIDER_WIDTH - SLIDER_GAP, height - 128)));
        int left = (width - columnWidth) / 2;
        top = Math.max(0, (height - diameter - 120) / 2);
        int wheelX = Math.min((width - diameter) / 2, left + columnWidth - diameter - SLIDER_WIDTH - SLIDER_GAP);
        wheel = addRenderableWidget(new Wheel(wheelX, top + 14, diameter));
        addRenderableWidget(new BrightnessSlider(wheel.getRight() + SLIDER_GAP, wheel.getY(), diameter));

        int hexWidth = Math.max(1, Math.min(columnWidth - CONTROL_HEIGHT - GAP, font.width("#FFFFFF") + 18));
        int previewX = (width - CONTROL_HEIGHT - GAP - hexWidth) / 2;
        int bottom = wheel.getBottom();
        hex = addRenderableWidget(hexField(font, previewX + CONTROL_HEIGHT + GAP, bottom + 24, hexWidth, hexInput));
        int buttonWidth = (columnWidth - GAP) / 2;
        done = addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, button -> {
            acceptColor.accept(selectedRgb);
            onClose();
        }).bounds(left, bottom + 84, buttonWidth, CONTROL_HEIGHT).build());
        addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL, button -> onClose())
                .bounds(left + buttonWidth + GAP, bottom + 84, columnWidth - buttonWidth - GAP, CONTROL_HEIGHT).build());
        addRenderableWidget(Button.builder(text("color_picker.random_brightness"), button -> {
            brightness = ThreadLocalRandom.current().nextFloat();
            updateFromHsv();
        }).bounds(left, bottom + 60, columnWidth, CONTROL_HEIGHT).build());
        hex.setResponder(this::updateHexInput);
        updateHexInput(hexInput);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float delta) {
        gui.centeredText(font, getTitle(), width / 2, top, 0xFFFFFFFF);
        gui.centeredText(font, WHEEL_LABEL, width / 2, wheel.getBottom() + 4, MenuScreen.SECONDARY);
        drawSwatch(gui, hex.getX() - GAP - CONTROL_HEIGHT, hex.getY(), CONTROL_HEIGHT, CONTROL_HEIGHT, selectedRgb);
        super.extractRenderState(gui, mouseX, mouseY, delta);
    }

    @Override
    public void onClose() {
        minecraft.gui.setScreen(parent);
    }

    private static float hueAt(double dx, double dy) {
        double angle = Math.atan2(dy, dx) / Math.TAU;
        return (float) (angle - Math.floor(angle));
    }

    private void selectRgb(int rgb) {
        selectedRgb = rgb;
        float[] hsv = Color.RGBtoHSB(rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255, null);
        // Keep the user's hue for grays, and both hue and saturation for black.
        if (hsv[1] > 0) hue = hsv[0];
        if (hsv[2] > 0) saturation = hsv[1];
        brightness = hsv[2];
    }

    private void updateHexInput(String input) {
        hexInput = input;
        int rgb = parseHex(input);
        done.active = rgb >= 0;
        validateHexField(hex, done.active);
        if (rgb >= 0 && rgb != selectedRgb) selectRgb(rgb);
    }

    private void updateFromHsv() {
        selectedRgb = Color.HSBtoRGB(hue, saturation, brightness) & RGB_MASK;
        String formatted = formatHex(selectedRgb);
        if (!formatted.equals(hexInput)) hex.setValue(formatted);
    }

    static EditBox hexField(Font font, int x, int y, int width, String value) {
        EditBox field = new EditBox(font, x, y, width, CONTROL_HEIGHT, HEX_LABEL);
        // Leave room to show invalid input instead of truncating an extra digit into a valid color.
        field.setMaxLength(64);
        field.setHint(Component.literal("#RRGGBB"));
        field.setValue(value);
        field.setTooltip(Tooltip.create(HEX_LABEL));
        return field;
    }

    static void validateHexField(EditBox field, boolean valid) {
        field.setTextColor(valid ? EditBox.DEFAULT_TEXT_COLOR : 0xFFFF8080);
        field.setTooltip(Tooltip.create(valid ? HEX_LABEL : INVALID_HEX));
    }

    static String formatHex(int rgb) {
        return "#" + HEX_FORMAT.toHexDigits(rgb & RGB_MASK, 6);
    }

    /** @return a 24-bit RGB color, or -1 when the input is not a complete color. */
    static int parseHex(String value) {
        String input = value.strip();
        if (!HEX_COLOR.matcher(input).matches()) return -1;
        return Integer.parseInt(input, input.charAt(0) == '#' ? 1 : 0, input.length(), 16);
    }

    private static void drawSwatch(GuiGraphicsExtractor gui, int x, int y, int width, int height, int rgb) {
        gui.fill(x, y, x + width, y + height, 0xFF000000 | rgb);
        gui.outline(x, y, width, height, 0xFFB0B0B0);
    }

    static final class Swatch extends Button.Plain {
        private final IntSupplier color;

        Swatch(int x, int y, int width, IntSupplier color, Runnable open) {
            super(x, y, width, CONTROL_HEIGHT, TITLE, button -> open.run(), DEFAULT_NARRATION);
            this.color = color;
            setTooltip(Tooltip.create(TITLE));
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor gui, int mouseX, int mouseY, float delta) {
            extractDefaultSprite(gui);
            int size = Math.min(getWidth(), getHeight()) - 6;
            if (size > 0) drawSwatch(gui, getX() + (getWidth() - size) / 2,
                    getY() + (getHeight() - size) / 2, size, size, color.getAsInt());
        }
    }

    private final class Wheel extends AbstractWidget {
        Wheel(int x, int y, int size) {
            super(x, y, size, size, WHEEL_LABEL);
        }

        @Override
        protected void extractWidgetRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float delta) {
            gui.blit(RenderPipelines.GUI_TEXTURED, WHEEL_TEXTURE, getX(), getY(), 0, 0,
                    getWidth(), getHeight(), TEXTURE_SIZE, TEXTURE_SIZE, TEXTURE_SIZE, TEXTURE_SIZE);
            double angle = hue * Math.TAU;
            double distance = saturation * radius();
            int x = (int) Math.round(getX() + radius() + Math.cos(angle) * distance);
            int y = (int) Math.round(getY() + radius() + Math.sin(angle) * distance);
            gui.outline(x - 4, y - 4, 9, 9, 0xFF000000);
            gui.outline(x - 3, y - 3, 7, 7, 0xFFFFFFFF);
            if (isFocused()) gui.outline(getX() - 1, getY() - 1, getWidth() + 2, getHeight() + 2, 0xFFB0B0B0);
            if (isHovered() && isMouseOver(mouseX, mouseY)) gui.requestCursor(CursorTypes.CROSSHAIR);
        }

        private double radius() { return getWidth() / 2.0; }

        @Override
        public boolean isMouseOver(double x, double y) {
            return visible && Math.hypot(x - getX() - radius(), y - getY() - radius()) <= radius();
        }

        @Override
        public void onClick(MouseButtonEvent event, boolean doubleClick) {
            select(event.x(), event.y());
        }

        @Override
        protected void onDrag(MouseButtonEvent event, double dx, double dy) {
            select(event.x(), event.y());
        }

        private void select(double x, double y) {
            double dx = x - getX() - radius(), dy = y - getY() - radius();
            if (dx != 0 || dy != 0) hue = hueAt(dx, dy);
            saturation = (float) Math.min(1, Math.hypot(dx, dy) / radius());
            updateFromHsv();
        }

        @Override
        public boolean keyPressed(KeyEvent event) {
            switch (event.key()) {
                case InputConstants.KEY_LEFT -> hue -= 1f / 72;
                case InputConstants.KEY_RIGHT -> hue += 1f / 72;
                case InputConstants.KEY_UP -> saturation = Math.min(1, saturation + .025f);
                case InputConstants.KEY_DOWN -> saturation = Math.max(0, saturation - .025f);
                default -> { return false; }
            }
            hue -= (float) Math.floor(hue);
            updateFromHsv();
            return true;
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
            defaultButtonNarrationText(output);
        }
    }

    private final class BrightnessSlider extends AbstractWidget {
        BrightnessSlider(int x, int y, int height) {
            super(x, y, SLIDER_WIDTH, height, Component.empty());
        }

        @Override
        protected void extractWidgetRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float delta) {
            int x = getX(), y = getY();
            gui.fillGradient(x, y, getRight(), getBottom(), Color.HSBtoRGB(hue, saturation, 1), 0xFF000000);
            gui.outline(x - 1, y - 1, getWidth() + 2, getHeight() + 2,
                    isFocused() ? 0xFFFFFFFF : 0xFFB0B0B0);
            int thumbY = y + Math.round((1 - brightness) * (getHeight() - 1));
            gui.outline(x - 2, thumbY - 2, getWidth() + 4, 5, 0xFF000000);
            gui.outline(x - 1, thumbY - 1, getWidth() + 2, 3, 0xFFFFFFFF);
            if (isHovered()) gui.requestCursor(CursorTypes.RESIZE_NS);
        }

        @Override
        public void onClick(MouseButtonEvent event, boolean doubleClick) {
            select(event.y());
        }

        @Override
        protected void onDrag(MouseButtonEvent event, double dx, double dy) {
            select(event.y());
        }

        private void select(double mouseY) {
            float value = (float) (1 - (mouseY - getY()) / Math.max(1, getHeight() - 1));
            setBrightness(value);
        }

        @Override
        public boolean keyPressed(KeyEvent event) {
            switch (event.key()) {
                case InputConstants.KEY_UP -> setBrightness(brightness + .025f);
                case InputConstants.KEY_DOWN -> setBrightness(brightness - .025f);
                case InputConstants.KEY_HOME -> setBrightness(0);
                case InputConstants.KEY_END -> setBrightness(1);
                default -> { return false; }
            }
            return true;
        }

        private void setBrightness(float value) {
            brightness = Math.clamp(value, 0, 1);
            updateFromHsv();
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
            output.add(NarratedElementType.TITLE, text("color_picker.brightness", Math.round(brightness * 100)));
        }
    }
}
