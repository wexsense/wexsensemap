package ru.wexsense.client.gui;

import com.mojang.blaze3d.platform.cursor.CursorTypes;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
import com.mojang.blaze3d.platform.InputConstants;
import ru.wexsense.client.map.ChunkPreview;
import ru.wexsense.client.render.ChunkPreviewRenderer;
import ru.wexsense.client.render.WorldMapRenderer;
import ru.wexsense.client.render.WorldMapRenderer.Viewport;

import static ru.wexsense.client.gui.WorldMapScreen.text;

import static ru.wexsense.client.map.TerrainMap.FLOOR_STEP;

final class ChunkPreviewPanel implements AutoCloseable {
    private static final double START_YAW = Math.toRadians(34), START_PITCH = Math.toRadians(36), START_ZOOM = 3;
    private static final double PITCH_LIMIT = Math.toRadians(88);
    private static final int INK = 0xfffafafa;
    private static final Identifier CLOSE = WorldMapScreen.icon("close");
    private final int x, z, focusY, grid;
    private ChunkPreview.Capture capture;
    private ChunkPreview chunk;
    private ChunkPreviewRenderer terrain;
    private int layers;
    private double yaw = START_YAW, pitch = START_PITCH, zoom = START_ZOOM;
    private double panX, panY;
    private boolean dragging;

    ChunkPreviewPanel(int x, int z, int focusY, int grid, ChunkPreview.Capture capture) {
        this.x = x;
        this.z = z;
        this.focusY = focusY;
        this.grid = grid;
        this.capture = capture;
    }

    void tick() {
        if (capture == null) return;
        chunk = capture.advance();
        if (chunk == null) return;
        capture = null;
        layers = chunk.height();
        if (layers > 0) terrain = new ChunkPreviewRenderer(chunk);
    }

    private record Layout(int left, int top, int right, int bottom, int header, int footer, int spacing, int padding) {
        int panelLeft() { return left + padding; }
        int panelRight() { return right - padding; }
        int headerTop() { return top + padding; }
        int footerTop() { return bottom - padding - footer; }
        boolean closes(double x, double y) {
            return x >= panelRight() - header && x < panelRight() && y >= headerTop() && y < headerTop() + header;
        }
        boolean inScene(double x, double y) {
            return x >= left && x < right && y >= headerTop() + header + spacing && y < footerTop() - spacing;
        }
    }

    private static Layout layout(Viewport area, float ui) {
        int header = Math.round(60 * ui), footer = Math.round(48 * ui);
        return new Layout(0, 0, area.width(), area.height(), header, footer,
                Math.round(8 * ui), Math.round(10 * ui));
    }

    void draw(GuiGraphicsExtractor gui, WorldMapRenderer renderer, Viewport area, float ui, double mouseX, double mouseY) {
        Layout box = layout(area, ui);
        int sceneTop = box.top, sceneBottom = box.bottom;
        gui.nextStratum();
        renderer.plate(gui, box.left, box.top, box.right - box.left, box.bottom - box.top, 0, 0xff0a0a0a);
        gui.nextStratum();
        if (terrain != null) {
            gui.enableScissor(box.left, sceneTop, box.right, sceneBottom);
            try {
                terrain.draw(gui, box.left, sceneTop, box.right - box.left, sceneBottom - sceneTop, layers, focusY,
                        yaw, pitch, zoom, panX * ui, panY * ui);
            } finally {
                gui.disableScissor();
            }
            if (dragging || box.inScene(mouseX, mouseY)) gui.requestCursor(CursorTypes.RESIZE_ALL);
        }
        gui.nextStratum();
        int panelWidth = box.panelRight() - box.panelLeft();
        renderer.previewGlassPlate(gui, box.panelLeft(), box.headerTop(), panelWidth, box.header, 15 * ui,
                WorldMapRenderer.GLASS_TINT, terrain);
        renderer.previewGlassPlate(gui, box.panelLeft(), box.footerTop(), panelWidth, box.footer, 15 * ui,
                WorldMapRenderer.GLASS_TINT, terrain);
        gui.nextStratum();

        String title = text("chunk_title", grid, grid, x, z).getString();
        String bounds = null;
        if (terrain != null) {
            bounds = text("chunk_height", chunk.minY(), chunk.minY() + layers - 1).getString();
            if (chunk.loadedChunks() < grid * grid) {
                bounds += " · " + text("chunk_partial", chunk.loadedChunks(), grid * grid).getString();
            }
            if (chunk.surfaceChunks() > 0) bounds += " · " + text("chunk_cached_surface").getString();
        }
        float titleX = box.panelLeft() + 20 * ui, titleSize = 27 * ui, boundsSize = 20 * ui;
        float end = box.panelRight() - box.header - 12 * ui;
        float boundsWidth = bounds == null ? 0 : renderer.textWidth(bounds, boundsSize);
        if (bounds != null) {
            boundsSize *= Math.min(1, (box.right - box.left) * .42f / Math.max(1, boundsWidth));
            boundsWidth = renderer.textWidth(bounds, boundsSize);
        }
        float titleRight = bounds == null ? box.panelRight() - box.header : end - boundsWidth - 20 * ui;
        titleSize *= Math.min(1, Math.max(1, titleRight - titleX) / Math.max(1, renderer.textWidth(title, titleSize)));
        renderer.text(gui, title, titleX, centeredY(box.headerTop(), box.header, titleSize), titleSize, INK);
        if (terrain == null) {
            String message = text(capture != null ? "loading" : chunk == null || chunk.loadedChunks() == 0
                    ? "chunk_unavailable" : "chunk_empty").getString();
            centered(gui, renderer, message, box, sceneTop, sceneBottom - sceneTop, 22 * ui);
        } else {
            renderer.text(gui, bounds, end - boundsWidth, centeredY(box.headerTop(), box.header, boundsSize), boundsSize, INK);
            centered(gui, renderer, text("chunk_controls").getString(), box, box.footerTop(), box.footer, 19 * ui);
        }

        float iconSize = 24 * ui, closeX = box.panelRight() - box.header * .5f,
                closeY = box.headerTop() + box.header * .5f;
        if (box.closes(mouseX, mouseY)) {
            gui.requestCursor(CursorTypes.POINTING_HAND);
            renderer.plate(gui, closeX - 19 * ui, closeY - 19 * ui, 38 * ui, 38 * ui, 9 * ui, 0xff39434b);
            gui.nextStratum();
        }
        renderer.icon(gui, CLOSE, closeX, closeY, iconSize, INK);
    }

    private static float centeredY(float top, float height, float textSize) {
        return top + (height - textSize) * .5f;
    }

    private static void centered(GuiGraphicsExtractor gui, WorldMapRenderer renderer, String text, Layout box,
                                 float top, float height, float size) {
        float width = renderer.textWidth(text, size);
        size *= Math.min(1, (box.panelRight() - box.panelLeft() - 20) / Math.max(1, width));
        renderer.text(gui, text, (box.left + box.right - renderer.textWidth(text, size)) * .5f,
                centeredY(top, height, size), size, INK);
    }

    boolean click(Viewport area, float ui, double x, double y) {
        Layout box = layout(area, ui);
        dragging = terrain != null && box.inScene(x, y);
        return box.closes(x, y);
    }

    void release() { dragging = false; }

    boolean drag(double dx, double dy, boolean shift) {
        if (!dragging) return false;
        if (shift) {
            panX += dx;
            panY += dy;
        } else turn(dx * .006, dy * .006);
        return true;
    }

    private void turn(double dx, double dy) {
        yaw = Math.IEEEremainder(yaw + dx, Math.TAU);
        pitch = Math.clamp(pitch + dy, -PITCH_LIMIT, PITCH_LIMIT);
    }

    void scroll(double amount, int slice) {
        if (terrain == null) return;
        if (slice != 0) cut(slice);
        else zoom = Math.clamp(zoom * Math.pow(1.18, amount), .55, 5);
    }

    private void cut(int blocks) { layers = Math.clamp(layers + blocks, 1, chunk.height()); }

    void key(int key) {
        if (terrain == null) return;
        switch (key) {
            case InputConstants.KEY_LEFT -> turn(-.14, 0);
            case InputConstants.KEY_RIGHT -> turn(.14, 0);
            case InputConstants.KEY_UP -> turn(0, .14);
            case InputConstants.KEY_DOWN -> turn(0, -.14);
            case InputConstants.KEY_PAGEUP -> cut(FLOOR_STEP);
            case InputConstants.KEY_PAGEDOWN -> cut(-FLOOR_STEP);
            case InputConstants.KEY_R -> {
                yaw = START_YAW;
                pitch = START_PITCH;
                zoom = START_ZOOM;
                panX = panY = 0;
                layers = chunk.height();
            }
            default -> { }
        }
    }

    @Override public void close() {
        if (capture != null) capture.cancel();
        if (terrain != null) terrain.close();
    }
}
