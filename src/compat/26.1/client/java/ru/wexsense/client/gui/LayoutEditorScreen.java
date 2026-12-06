package ru.wexsense.client.gui;

import org.lwjgl.glfw.GLFW;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.cursor.CursorTypes;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import ru.wexsense.client.WexSenseClient;
import ru.wexsense.client.config.ConfigStore;
import ru.wexsense.client.config.ConfigStore.Corner;
import ru.wexsense.client.config.ConfigStore.Settings;
import ru.wexsense.client.render.MinimapHud;
import ru.wexsense.client.render.MinimapHud.Layout;

import java.util.List;

import static ru.wexsense.client.config.ConfigStore.Settings.MAX_SIZE;
import static ru.wexsense.client.config.ConfigStore.Settings.MIN_SIZE;
import static ru.wexsense.client.gui.MenuScreen.text;

public final class LayoutEditorScreen extends Screen {
    private static final int HANDLE = 11, HIT_RADIUS = 16;
    private static final int GAP = MenuScreen.GAP, CONTROL_HEIGHT = MenuScreen.CONTROL_HEIGHT;
    private static final int PANEL_PADDING = 6, EDGE_MARGIN = 6;
    private static final int GUIDE = 0xb2ffffff;
    private static final Component HINT = text("layout.hint"), SNAP_HINT = text("layout.snap_hint");

    private final Screen parent;
    private final ConfigStore config;
    private final Settings settings;
    // Only layout fields are used on this draft; render the preview with the active profile's visual settings.
    private final Settings draft = new Settings();
    private int panelLeft, panelWidth, panelTop, panelHeight, buttonsOffset, statusSize = -1;
    private List<FormattedCharSequence> statusLines, hintLines, snapLines;
    private Button applyButton, cancelButton;
    private boolean moving, guideX, guideY;
    private Handle resizing;
    private double grabX, grabY;
    private int anchorX, anchorY;

    public LayoutEditorScreen(Screen parent) {
        super(text("layout.edit"));
        this.parent = parent;
        this.config = WexSenseClient.config();
        this.settings = config.active();
        copyLayout(settings, draft);
    }

    @Override
    protected void init() {
        endDrag();
        setDragging(false);
        panelWidth = Math.min(340, width - 2 * EDGE_MARGIN);
        panelLeft = (width - panelWidth) / 2;
        int available = Math.max(1, panelWidth - 2 * PANEL_PADDING);
        hintLines = font.split(HINT, available);
        snapLines = font.split(SNAP_HINT, available);
        statusSize = -1;
        int buttonWidth = (available - GAP) / 2;
        applyButton = addRenderableWidget(Button.builder(text("layout.apply"), button -> apply())
                .bounds(panelLeft + PANEL_PADDING, 0, buttonWidth, CONTROL_HEIGHT).build());
        cancelButton = addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL, button -> onClose())
                .bounds(panelLeft + PANEL_PADDING + buttonWidth + GAP, 0, available - buttonWidth - GAP, CONTROL_HEIGHT).build());
        Layout layout = MinimapHud.layout(minecraft, draft);
        measurePanel(layout.size());
        positionControls(layout, minecraft.getWindow().getGuiScale());
    }

    @Override
    public boolean isInGameUi() {
        return minecraft.level != null;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float delta) {
        Layout layout = MinimapHud.layout(minecraft, draft);
        var window = minecraft.getWindow();
        int scale = window.getGuiScale();
        boolean heightChanged = measurePanel(layout.size());
        if (heightChanged || !moving && resizing == null && !isDragging()) positionControls(layout, scale);
        double px = (double) mouseX * scale, py = (double) mouseY * scale;
        boolean overControls = getChildAt(mouseX, mouseY).isPresent();
        Handle hovered = overControls ? null : hitHandle(layout, px, py);
        boolean canGrab = !overControls && contains(layout, px, py);

        gui.nextStratum();
        gui.pose().pushMatrix().scale(1f / scale);
        if (moving) {
            int sx = window.getWidth() / 2, sy = window.getHeight() / 2;
            int inset = MinimapHud.layoutInset(window.getWidth(), window.getHeight());
            drawGuide(gui, sx, 0, sx + 1, window.getHeight(), guideX && draft.centerX);
            drawGuide(gui, 0, sy, window.getWidth(), sy + 1, guideY && draft.centerY);
            if (guideX && !draft.centerX) {
                int edge = layout.x() == inset ? inset : window.getWidth() - inset - 1;
                drawGuide(gui, edge, 0, edge + 1, window.getHeight(), true);
            }
            if (guideY && !draft.centerY) {
                int edge = layout.y() == inset ? inset : window.getHeight() - inset - 1;
                drawGuide(gui, 0, edge, window.getWidth(), edge + 1, true);
            }
        }
        gui.pose().popMatrix();

        var hud = WexSenseClient.hud();
        float partialTick = minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        boolean inspect = canGrab && hovered == null && !moving && resizing == null;
        boolean preview = hud != null && hud.renderPreview(gui, settings, layout.x(), layout.y(), layout.size(), partialTick,
                inspect ? px : Double.NaN, inspect ? py : Double.NaN);
        gui.nextStratum();
        gui.pose().pushMatrix().scale(1f / scale);
        int x = layout.x(), y = layout.y(), size = layout.size();
        if (!preview) gui.fill(x, y, x + size, y + size, 0xcf20252d);
        gui.outline(x, y, size, size, moving || resizing != null || canGrab ? 0xffffffff : 0x80ffffff);
        for (Handle handle : Handle.values()) drawHandle(gui, layout, handle, handle == hovered || handle == resizing);
        gui.pose().popMatrix();
        if (resizing != null || hovered != null) gui.requestCursor(CursorTypes.CROSSHAIR);
        else if (moving || canGrab) gui.requestCursor(CursorTypes.RESIZE_ALL);

        gui.nextStratum();
        gui.fill(panelLeft, panelTop, panelLeft + panelWidth, panelTop + panelHeight, 0xb0000000);
        int yText = drawPanelLines(gui, statusLines, panelTop + PANEL_PADDING, 0xffffffff) + GAP;
        yText = drawPanelLines(gui, hintLines, yText, 0xffffffff) + 2;
        drawPanelLines(gui, snapLines, yText, MenuScreen.SECONDARY);
        super.extractRenderState(gui, mouseX, mouseY, delta);
    }

    private boolean measurePanel(int size) {
        if (statusSize == size) return false;
        statusSize = size;
        statusLines = font.split(text("layout.status", size), Math.max(1, panelWidth - 2 * PANEL_PADDING));
        int oldHeight = panelHeight;
        buttonsOffset = PANEL_PADDING + GAP + 2 + GAP
                + (statusLines.size() + hintLines.size() + snapLines.size()) * (font.lineHeight + 1);
        panelHeight = buttonsOffset + CONTROL_HEIGHT + PANEL_PADDING;
        return oldHeight != panelHeight;
    }

    private int drawPanelLines(GuiGraphicsExtractor gui, List<FormattedCharSequence> lines, int y, int color) {
        for (var line : lines) {
            gui.centeredText(font, line, width / 2, y, color);
            y += font.lineHeight + 1;
        }
        return y;
    }

    private static void drawGuide(GuiGraphicsExtractor gui, int x0, int y0, int x1, int y1, boolean active) {
        gui.fill(x0, y0, x1, y1, active ? GUIDE : 0x578ca4b8);
    }

    private static void drawHandle(GuiGraphicsExtractor gui, Layout rect, Handle handle, boolean hovered) {
        int x = handle.x(rect), y = handle.y(rect);
        int dx = -handle.sx, dy = -handle.sy;
        int outerX = x + dx * HANDLE, outerY = y + dy * HANDLE;
        int color = hovered ? 0xffffffff : 0xbfffffff;
        gui.fill(Math.min(x, outerX), y - (dy < 0 ? 3 : 0), Math.max(x, outerX), y + (dy > 0 ? 3 : 0), color);
        gui.fill(x - (dx < 0 ? 3 : 0), Math.min(y, outerY), x + (dx > 0 ? 3 : 0), Math.max(y, outerY), color);
    }

    private void positionControls(Layout layout, int scale) {
        int bottom = Math.max(0, height - panelHeight - EDGE_MARGIN);
        boolean overlapsBottom = layout.x() < (panelLeft + panelWidth) * scale
                && layout.x() + layout.size() > panelLeft * scale
                && layout.y() + layout.size() > bottom * scale;
        panelTop = overlapsBottom && (layout.y() >= (panelHeight + EDGE_MARGIN) * scale || layout.y() > height * scale / 2)
                ? Math.min(EDGE_MARGIN, bottom) : bottom;
        applyButton.setY(panelTop + buttonsOffset);
        cancelButton.setY(panelTop + buttonsOffset);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) return true;
        if (event.button() != GLFW.GLFW_MOUSE_BUTTON_LEFT) return false;
        Layout layout = MinimapHud.layout(minecraft, draft);
        int scale = minecraft.getWindow().getGuiScale();
        double x = event.x() * scale, y = event.y() * scale;
        Handle handle = hitHandle(layout, x, y);
        if (handle != null) {
            clearFocus();
            resizing = handle;
            anchorX = handle.sx < 0 ? layout.x() + layout.size() : layout.x();
            anchorY = handle.sy < 0 ? layout.y() + layout.size() : layout.y();
            grabX = x - handle.x(layout);
            grabY = y - handle.y(layout);
            return true;
        }
        if (!contains(layout, x, y)) return false;
        clearFocus();
        grabX = x - layout.x();
        grabY = y - layout.y();
        moving = true;
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if ((!moving && resizing == null) || event.button() != GLFW.GLFW_MOUSE_BUTTON_LEFT) return super.mouseDragged(event, dx, dy);
        var window = minecraft.getWindow();
        int scale = window.getGuiScale();
        double x = event.x() * scale - grabX, y = event.y() * scale - grabY;
        int w = window.getWidth(), h = window.getHeight();
        int inset = MinimapHud.layoutInset(w, h);
        if (resizing != null) {
            int capX = resizing.sx < 0 ? anchorX - inset : w - inset - anchorX;
            int capY = resizing.sy < 0 ? anchorY - inset : h - inset - anchorY;
            int maximum = Math.min(MAX_SIZE, Math.min(capX, capY));
            int minimum = Math.min(MIN_SIZE, Math.min(w, h) - 2 * inset);
            if (maximum < minimum) return true;
            int size = Math.clamp((int) Math.round(((x - anchorX) * resizing.sx + (y - anchorY) * resizing.sy) / 2),
                    minimum, maximum);
            draft.size = Math.max(size, MIN_SIZE);
            place((resizing.sx < 0 ? anchorX - size : anchorX) - inset,
                    (resizing.sy < 0 ? anchorY - size : anchorY) - inset,
                    w - size - 2 * inset, h - size - 2 * inset, false, false);
            return true;
        }

        int size = MinimapHud.layout(minecraft, draft).size();
        int maxX = w - size - 2 * inset, maxY = h - size - 2 * inset;
        boolean snap = !InputConstants.isKeyDown(minecraft.getWindow(), GLFW.GLFW_KEY_LEFT_SHIFT)
                && !InputConstants.isKeyDown(minecraft.getWindow(), GLFW.GLFW_KEY_RIGHT_SHIFT);
        Snap sx = snap(x - inset, maxX, snap ? scale * 5 : 0), sy = snap(y - inset, maxY, snap ? scale * 5 : 0);
        guideX = sx.snapped;
        guideY = sy.snapped;
        place(sx.position, sy.position, maxX, maxY, sx.center, sy.center);
        return true;
    }

    private static Snap snap(double position, int travel, int threshold) {
        int offset = Math.clamp((int) Math.round(position), 0, travel);
        int range = Math.min(threshold, travel / 8);
        if (range > 0) {
            int center = travel / 2;
            if (Math.abs(offset - center) <= range) return new Snap(center, true, true);
            if (offset <= range) return new Snap(0, false, true);
            if (travel - offset <= range) return new Snap(travel, false, true);
        }
        return new Snap(offset, false, false);
    }

    private void place(int x, int y, int maxX, int maxY, boolean centerX, boolean centerY) {
        int right = maxX - x, bottom = maxY - y;
        boolean fromRight = right < x || right == x && (draft.corner == Corner.TOP_RIGHT || draft.corner == Corner.BOTTOM_RIGHT);
        boolean fromBottom = bottom < y || bottom == y && (draft.corner == Corner.BOTTOM_LEFT || draft.corner == Corner.BOTTOM_RIGHT);
        draft.corner = fromBottom ? (fromRight ? Corner.BOTTOM_RIGHT : Corner.BOTTOM_LEFT)
                : (fromRight ? Corner.TOP_RIGHT : Corner.TOP_LEFT);
        draft.offsetX = fromRight ? right : x;
        draft.offsetY = fromBottom ? bottom : y;
        draft.centerX = centerX;
        draft.centerY = centerY;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if ((moving || resizing != null) && event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            endDrag();
            return true;
        }
        return super.mouseReleased(event);
    }

    private void endDrag() {
        moving = guideX = guideY = false;
        resizing = null;
    }

    private static Handle hitHandle(Layout layout, double x, double y) {
        for (Handle handle : Handle.values()) {
            if (Math.abs(x - handle.x(layout)) <= HIT_RADIUS && Math.abs(y - handle.y(layout)) <= HIT_RADIUS) return handle;
        }
        return null;
    }

    private static boolean contains(Layout layout, double x, double y) {
        return x >= layout.x() && x < layout.x() + layout.size()
                && y >= layout.y() && y < layout.y() + layout.size();
    }

    private static void copyLayout(Settings from, Settings to) {
        to.corner = from.corner;
        to.offsetX = from.offsetX;
        to.offsetY = from.offsetY;
        to.centerX = from.centerX;
        to.centerY = from.centerY;
        to.size = from.size;
    }

    private void apply() {
        if (config.active() == settings) {
            copyLayout(draft, settings);
            config.saveSettings();
        }
        onClose();
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    private record Snap(int position, boolean center, boolean snapped) { }

    private enum Handle {
        TOP_LEFT(-1, -1), TOP_RIGHT(1, -1), BOTTOM_LEFT(-1, 1), BOTTOM_RIGHT(1, 1);

        final int sx, sy;
        Handle(int sx, int sy) { this.sx = sx; this.sy = sy; }
        int x(Layout rect) { return rect.x() + (sx < 0 ? 0 : rect.size()); }
        int y(Layout rect) { return rect.y() + (sy < 0 ? 0 : rect.size()); }
    }
}
