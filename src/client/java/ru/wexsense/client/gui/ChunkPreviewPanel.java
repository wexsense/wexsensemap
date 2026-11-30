package ru.wexsense.client.gui;

import com.mojang.blaze3d.platform.cursor.CursorTypes;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;
import ru.wexsense.client.map.ChunkPreview;
import ru.wexsense.client.render.ChunkPreviewRenderer;
import ru.wexsense.client.render.WorldMapRenderer;
import ru.wexsense.client.render.WorldMapRenderer.Viewport;

import static ru.wexsense.client.gui.WorldMapScreen.text;
import static ru.wexsense.client.map.ChunkPreview.GRID;
import static ru.wexsense.client.map.TerrainMap.FLOOR_STEP;

final class ChunkPreviewPanel implements AutoCloseable {
    private static final double START_YAW = Math.toRadians(34), START_PITCH = Math.toRadians(36);
    private static final double PITCH_LIMIT = Math.toRadians(88);
    private static final int INK = 0xfffafafa, MUTED = 0xffb6b7bd;
    private static final Identifier CLOSE = WorldMapScreen.icon("close");
    private final int x, z;
    private ChunkPreview.Capture capture;
    private ChunkPreview chunk;
    private ChunkPreviewRenderer terrain;
    private int layers;
    private double yaw = START_YAW, pitch = START_PITCH, zoom = 1;
    private double panX, panY;
    private boolean dragging;

    ChunkPreviewPanel(int x, int z, ChunkPreview.Capture capture) {
        this.x = x;
        this.z = z;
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

    private record Layout(int left, int top, int right, int bottom, int header, int footer) {
        boolean closes(double x, double y) { return x >= right - header && x < right && y >= top && y < top + header; }
        boolean inScene(double x, double y) { return x >= left && x < right && y >= top + header && y < bottom - footer; }
    }

    private static Layout layout(Viewport area, float ui) {
        int inset = Math.round(22 * ui), header = Math.round(60 * ui), footer = Math.round(48 * ui);
        int width = Math.min(area.width() - inset * 2, Math.round(1440 * ui));
        int left = (area.width() - width) / 2;
        return new Layout(left, inset, left + width, area.height() - inset, header, footer);
    }

    void draw(GuiGraphics gui, WorldMapRenderer renderer, Viewport area, float ui, double mouseX, double mouseY) {
        Layout box = layout(area, ui);
        int sceneTop = box.top + box.header, sceneBottom = box.bottom - box.footer;
        gui.nextStratum();
        renderer.plate(gui, box.left, box.top, box.right - box.left, box.bottom - box.top, 22 * ui, 0xff111619);
        gui.nextStratum();
        renderer.plate(gui, box.left, box.top, box.right - box.left, box.header, 19 * ui, 0xff1d252a);
        if (terrain != null) {
            terrain.draw(gui, box.left, sceneTop, box.right - box.left, sceneBottom - sceneTop, layers, yaw, pitch, zoom,
                    panX * ui, panY * ui);
            if (dragging || box.inScene(mouseX, mouseY)) gui.requestCursor(CursorTypes.RESIZE_ALL);
        }
        gui.nextStratum();

        String title = text("chunk_title", x, z).getString();
        renderer.text(gui, title, box.left + 20 * ui, box.top + 14 * ui, 27 * ui, INK);
        if (terrain == null) {
            String message = text(capture != null ? "loading" : chunk == null || chunk.loadedChunks() == 0
                    ? "chunk_unavailable" : "chunk_empty").getString();
            centered(gui, renderer, message, box, (sceneTop + sceneBottom) * .5f - 12 * ui, 22 * ui);
        } else {
            String bounds = text("chunk_height", chunk.minY(), chunk.minY() + layers - 1).getString();
            if (chunk.loadedChunks() < GRID * GRID) {
                bounds += " · " + text("chunk_partial", chunk.loadedChunks(), GRID * GRID).getString();
            }
            if (chunk.surfaceChunks() > 0) bounds += " · " + text("chunk_cached_surface").getString();
            float end = box.right - box.header - 9 * ui;
            float left = end - renderer.textWidth(bounds, 20 * ui);
            if (left > box.left + 30 * ui + renderer.textWidth(title, 27 * ui)) {
                renderer.text(gui, bounds, left, box.top + 19 * ui, 20 * ui, MUTED);
            }
            centered(gui, renderer, text("chunk_controls").getString(), box, sceneBottom + 12 * ui, 19 * ui);
        }

        float iconSize = 24 * ui, closeX = box.right - box.header * .5f, closeY = box.top + box.header * .5f;
        if (box.closes(mouseX, mouseY)) {
            gui.requestCursor(CursorTypes.POINTING_HAND);
            renderer.plate(gui, closeX - 19 * ui, closeY - 19 * ui, 38 * ui, 38 * ui, 9 * ui, 0xff39434b);
            gui.nextStratum();
        }
        renderer.icon(gui, CLOSE, closeX, closeY, iconSize, INK);
    }

    private static void centered(GuiGraphics gui, WorldMapRenderer renderer, String text, Layout box, float y, float size) {
        float width = renderer.textWidth(text, size);
        size *= Math.min(1, (box.right - box.left - 20) / Math.max(1, width));
        renderer.text(gui, text, (box.left + box.right - renderer.textWidth(text, size)) * .5f, y, size, MUTED);
    }

    boolean click(Viewport area, float ui, double x, double y) {
        Layout box = layout(area, ui);
        dragging = terrain != null && box.inScene(x, y);
        return box.closes(x, y);
    }

    void release() { dragging = false; }

    void drag(double dx, double dy, boolean shift) {
        if (!dragging) return;
        if (shift) {
            panX += dx;
            panY += dy;
        } else turn(dx * .006, dy * .006);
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
            case GLFW.GLFW_KEY_LEFT -> turn(-.14, 0);
            case GLFW.GLFW_KEY_RIGHT -> turn(.14, 0);
            case GLFW.GLFW_KEY_UP -> turn(0, .14);
            case GLFW.GLFW_KEY_DOWN -> turn(0, -.14);
            case GLFW.GLFW_KEY_PAGE_UP -> cut(FLOOR_STEP);
            case GLFW.GLFW_KEY_PAGE_DOWN -> cut(-FLOOR_STEP);
            case GLFW.GLFW_KEY_R -> {
                yaw = START_YAW;
                pitch = START_PITCH;
                zoom = 1;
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
