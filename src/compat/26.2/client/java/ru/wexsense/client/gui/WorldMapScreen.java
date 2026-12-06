package ru.wexsense.client.gui;

import com.mojang.blaze3d.platform.InputConstants;
import org.lwjgl.glfw.GLFW;
import com.mojang.blaze3d.platform.cursor.CursorTypes;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.ARGB;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.levelgen.Heightmap;
import ru.wexsense.client.WexSenseClient;
import ru.wexsense.client.config.ConfigStore.DeathMark;
import ru.wexsense.client.config.ConfigStore.MapView;
import ru.wexsense.client.config.ConfigStore.Marker;
import ru.wexsense.client.config.ConfigStore.PlayerMarker;
import ru.wexsense.client.config.ConfigStore.Settings;
import ru.wexsense.client.config.ConfigStore.Waypoint;
import ru.wexsense.client.config.MarkerDoubleClick;
import ru.wexsense.client.map.WorldArchive;
import ru.wexsense.client.map.WorldArchive.Info;
import ru.wexsense.client.map.WorldArchive.Source;
import ru.wexsense.client.render.WorldMapRenderer;
import ru.wexsense.client.render.WorldMapRenderer.Viewport;

import static ru.wexsense.client.map.TerrainMap.FLOOR_STEP;

public final class WorldMapScreen extends Screen {
    private static final int WORLD_LIMIT = 30_000_000;
    private static final int BACKGROUND = 0xff171717, PLATE = WorldMapRenderer.GLASS_TINT, POPUP = 0xd90a0a0a;
    private static final int HOVER = 0xc42a2b30, ACTIVE = 0xc4383e47, INK = 0xfffafafa, SECONDARY = 0xffb6b7bd;
    private static final int SELECTED = 0xffdce3eb, SWITCH_ON = 0xc4626c79;
    private static final Tool[] TOOLS = Tool.values();
    private static final Identifier CLOSE = icon("close");

    private enum Tool {
        SETTINGS("settings"), IN("plus"), OUT("minus"), PLAYER("follow"), CAVE("cave"), COORDS("coordinates"), WORLDS("worlds");
        final String icon;
        final Identifier texture;
        Tool(String icon) { this.icon = icon; this.texture = WorldMapScreen.icon(icon); }
    }

    private enum Panel { NONE, SETTINGS, COORDS, WORLDS, MARKER }
    private enum MarkerAction {
        EDIT, PIN, COPY, TELEPORT, DELETE;

        Component label(Marker mark) {
            return switch (this) {
                case EDIT -> MenuScreen.text(mark instanceof DeathMark ? "deaths.details" : "waypoint.edit");
                case PIN -> text(mark.pinned ? "unpin_marker" : "pin_marker");
                case COPY -> text("copy_marker_coords");
                case TELEPORT -> MenuScreen.text("waypoint.teleport");
                case DELETE -> MenuScreen.text(mark instanceof DeathMark ? "deaths.delete" : "waypoint.delete");
            };
        }
    }
    private static final MarkerAction[] MARKER_ACTIONS = MarkerAction.values();
    private record Rect(float x, float y, float w, float h) {
        boolean has(double px, double py) { return px >= x && px < x + w && py >= y && py < y + h; }
    }
    private record ProbeKey(int x, int z, Integer caveY) { }

    private final WorldArchive archive = WexSenseClient.terrain().archive();
    private final Screen parent;
    private WorldMapRenderer renderer;
    private Source source;
    private CompletableFuture<List<Source>> discovering;
    private List<Source> worlds = List.of();
    private final WorldMapCamera camera = new WorldMapCamera();
    private final MarkerDoubleClick deletion = new MarkerDoubleClick();
    private final List<Marker> visibleMarks = new ArrayList<>();
    private Integer playerLayer, caveY;
    private ChunkPreviewPanel preview;
    private boolean dragging, previewCursorWrapped, previewGridDragging;
    private boolean centerWhenReady;
    private int worldScroll, tick;
    private Panel panel = Panel.NONE;
    private MapCoordinateField coordinates;
    private Component coordinateError;
    private float markerMenuX, markerMenuY;
    private BlockPos markerPosition;
    private Marker contextMarker;
    private ProbeKey probeKey;
    private CompletableFuture<Info> probing;
    private Info savedInfo;
    private int nextProbe;
    private final BlockPos.MutableBlockPos biomeProbe = new BlockPos.MutableBlockPos();
    private int liveProbeTick = -1, liveProbeX, liveProbeZ;
    private Info liveInfo;
    private float biomeWidth, biomeFade = 1;
    private String biomeName, previousBiome;
    private final float[] switchProgress = new float[5];
    private long previousFrame;
    private float elapsedMs;
    private float worldPanelWidth;
    private double cursorX = Double.NaN, cursorZ;
    private double cursorHeight = Double.NaN;

    public WorldMapScreen(Screen parent) {
        super(text("title"));
        this.parent = parent;
    }

    @Override protected void init() {
        dragging = false;
        deletion.clear();
        panel = Panel.NONE;
        contextMarker = null;
        coordinates = null;
        previousFrame = 0;
        cursorX = cursorHeight = Double.NaN;
        Arrays.fill(switchProgress, Float.NaN);
        if (renderer == null) renderer = new WorldMapRenderer(minecraft);
        if (source == null) {
            source = WexSenseClient.terrain().mapSource();
            if (source == null) return;
            restoreView(true);
        }
        if (renderer.view() == null || renderer.view().isClosed()) renderer.open(archive, source);
        probeKey = null;
    }

    public boolean showsCurrentTerrain() {
        Source current = WexSenseClient.terrain().mapSource();
        return source != null && current != null && source.path().equals(current.path());
    }

    public Integer terrainY() { return caveY == null ? playerLayer : caveY; }
    public boolean isCaveMode() { return caveY != null; }

    private Viewport viewport() {
        var window = minecraft.getWindow();
        return camera.viewport(window.getWidth(), window.getHeight());
    }

    private int dpi() { return minecraft.getWindow().getGuiScale(); }
    private static float ui(Viewport v) {
        float preferred = Math.clamp(Math.min(v.width() / 1920f, v.height() / 1080f), .52f, 1.55f);
        float leftColumnHeight = WexSenseClient.config().active().compass ? 750 : 580;
        return Math.min(preferred, Math.min(v.height() / leftColumnHeight, v.width() / 458f));
    }

    @Override public boolean isPauseScreen() { return false; }
    @Override public void extractBackground(GuiGraphicsExtractor gui, int x, int y, float delta) { }

    @Override public void tick() {
        tick++;
        if (minecraft.level == null || minecraft.player == null) {
            onClose();
            return;
        }
        if (preview != null) preview.tick();
        if (centerWhenReady && renderer.view() != null && renderer.view().ready()) {
            BlockPos anchor = renderer.view().center();
            if (anchor != null) move(anchor.getX() + .5, anchor.getZ() + .5);
            centerWhenReady = false;
        }
        if (discovering != null && discovering.isDone()) {
            if (!discovering.isCompletedExceptionally()) {
                worlds = discovering.getNow(List.of());
                worldPanelWidth = 0;
                for (Source world : worlds) {
                    worldPanelWidth = Math.max(worldPanelWidth, renderer.textWidth(worldName(world), 19) + 42);
                    worldPanelWidth = Math.max(worldPanelWidth, renderer.textWidth(dimensionName(world.dimension()), 16) + 42);
                }
            }
            discovering = null;
        }
        if (probing != null && probing.isDone()) {
            if (!probing.isCompletedExceptionally()) savedInfo = probing.getNow(null);
            probing = null;
        }
    }

    @Override public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float delta) {
        long now = System.nanoTime();
        elapsedMs = previousFrame == 0 ? 0 : Math.min(50, (now - previousFrame) / 1_000_000f);
        previousFrame = now;
        camera.update(elapsedMs);
        Viewport v = viewport();
        int dpi = dpi();
        var window = minecraft.getWindow();
        float mx = (float) (minecraft.mouseHandler.getScaledXPos(window) * dpi);
        float my = (float) (minecraft.mouseHandler.getScaledYPos(window) * dpi);
        float ui = ui(v), markerSide = 27 * ui;
        boolean compass = WexSenseClient.config().active().compass;
        boolean overMap = panel == Panel.NONE && mapPointer(v, mx, my);
        if (dragging) gui.requestCursor(CursorTypes.RESIZE_ALL);
        gui.nextStratum();
        gui.pose().pushMatrix().scale(1f / dpi);
        try {
            gui.fill(0, 0, v.width(), v.height(), BACKGROUND);
            if (preview != null) {
                preview.draw(gui, renderer, v, ui, mx, my);
                return;
            }
            gui.nextStratum();
            renderer.drawTerrain(gui, v, terrainY(), showsCurrentTerrain());
            gui.nextStratum();
            Settings settings = WexSenseClient.config().active();
            collectVisibleMarkers(v, markerSide, settings);
            Marker hovered = overMap && !dragging ? markerUnderPointer(v, markerSide, mx, my) : null;
            if (!dragging) deletion.retain(hovered);
            renderer.chunkGrid(gui, v, mx, my, settings.worldMapChunkGrid,
                    overMap && !dragging && hovered == null && my > 62 * ui);
            gui.nextStratum();
            drawContent(gui, v, ui, markerSide, hovered, settings);
            gui.nextStratum();
            drawStatus(gui, v, ui, overMap ? mx : v.width() * .5f, overMap ? my : v.height() * .5f);
            if (compass) renderer.compass(gui, ui);
            Tool hoveredTool = drawTools(gui, v, ui, mx, my);
            if (panel != Panel.NONE) {
                gui.nextStratum();
                drawPanel(gui, v, ui, mx, my);
            } else if (!dragging && hoveredTool != null) {
                Rect tool = toolRect(v, hoveredTool);
                Component hint = text("tool." + hoveredTool.icon);
                if (hoveredTool == Tool.CAVE && caveY != null) hint = text("cave_hint");
                String message = hint.getString();
                tooltip(gui, v, ui, message, tool.x + tool.w + 13 * ui, tool.y + tool.h * .2f, true);
            } else if (!dragging && hovered != null) {
                tooltip(gui, v, ui, markerName(hovered), mx + 13 * ui, my + 12 * ui, true);
            }
        } finally {
            gui.pose().popMatrix();
        }
    }

    private void drawStatus(GuiGraphicsExtractor gui, Viewport v, float ui, float px, float py) {
        double targetX = v.worldX(px), targetZ = v.worldZ(py);
        double weight = -Math.expm1(-elapsedMs / 62.0);
        if (!Double.isFinite(cursorX) || Math.abs(targetX - cursorX) > v.width() / v.zoom()
                || Math.abs(targetZ - cursorZ) > v.height() / v.zoom()) {
            cursorX = targetX;
            cursorZ = targetZ;
        } else {
            cursorX = settle(cursorX, targetX, weight);
            cursorZ = settle(cursorZ, targetZ, weight);
        }
        int x = floorBlock(cursorX), z = floorBlock(cursorZ);
        Info info = infoAt(floorBlock(targetX), floorBlock(targetZ));
        Integer y = terrainY() != null ? terrainY() : info == null ? null : info.y();
        if (y == null) cursorHeight = Double.NaN;
        else cursorHeight = !Double.isFinite(cursorHeight) ? y : settle(cursorHeight, y, weight);
        String elevation = y == null ? "—" : Long.toString(Math.round(cursorHeight));
        var biome = info == null || info.biome() == null ? null : Identifier.tryParse(info.biome());
        String name = biome == null ? text("unexplored").getString() : Component.translatable(biome.toLanguageKey("biome")).getString();
        if (biome != null && name.equals(biome.toLanguageKey("biome"))) name = biome.getPath().replace('_', ' ');
        double zoom = camera.targetZoom();
        String scale = (zoom == Math.rint(zoom) ? Integer.toString((int) zoom) : Double.toString(zoom)) + "x " + elevation;
        String position = x + " " + elevation + " " + z;
        float size = Math.min(30 * ui, v.width() / 32f), gap = 13 * ui, padding = 20 * ui;
        float scaleWidth = 200 * ui, positionWidth = 270 * ui;
        float inset = WexSenseClient.config().active().compass ? WorldMapRenderer.compassEdge(ui) + gap : padding;
        float maxName = Math.max(20, v.width() - scaleWidth - positionWidth - 2 * gap - 2 * padding - 2 * inset);
        name = fit(name, size, maxName);
        float targetWidth = renderer.textWidth(name, size) + padding * 2;
        if (biomeName == null || biomeWidth > maxName + 2 * padding) {
            biomeName = name;
            biomeWidth = targetWidth;
            previousBiome = null;
        } else if (!biomeName.equals(name)) {
            if (biomeFade > .5f || previousBiome == null) previousBiome = biomeName;
            biomeName = name;
            biomeFade = 0;
        }
        biomeWidth = ease(biomeWidth, targetWidth, 82);
        biomeFade = Math.min(1, biomeFade + elapsedMs / 145f);
        float h = size * 1.55f, left = (v.width() - scaleWidth - biomeWidth - positionWidth - gap * 2) * .5f;
        float top = 10 * ui;
        status(gui, scale, left, top, scaleWidth, h, size);
        float biomeX = left + scaleWidth + gap;
        renderer.glassPlate(gui, biomeX, top, biomeWidth, h, h * .5f, PLATE);
        if (previousBiome != null && biomeFade < 1) statusText(gui, previousBiome, biomeX, top, biomeWidth, h, size, 1 - biomeFade);
        statusText(gui, biomeName, biomeX, top, biomeWidth, h, size, biomeFade);
        status(gui, position, left + scaleWidth + biomeWidth + gap * 2, top, positionWidth, h, size);
    }

    private static double settle(double before, double target, double weight) {
        return Math.abs(before - target) < .015 ? target : before + (target - before) * weight;
    }

    private void status(GuiGraphicsExtractor gui, String text, float x, float y, float w, float h, float size) {
        renderer.glassPlate(gui, x, y, w, h, h * .5f, PLATE);
        float natural = renderer.tabularWidth(text, size);
        float scaled = size * Math.min(1, (w - h * .68f) / natural);
        float width = renderer.tabularWidth(text, scaled);
        renderer.tabularText(gui, text, x + (w - width) * .5f, y + (h - scaled * 1.18f) * .5f, scaled, INK);
    }

    private void statusText(GuiGraphicsExtractor gui, String text, float x, float y, float w, float h, float size, float opacity) {
        float natural = renderer.textWidth(text, size);
        if (natural == 0 || opacity <= 0) return;
        float scaled = size * Math.min(1, (w - h * .68f) / natural);
        float width = renderer.textWidth(text, scaled);
        renderer.text(gui, text, x + (w - width) * .5f, y + (h - scaled * 1.18f) * .5f, scaled, ARGB.multiplyAlpha(INK, opacity));
    }

    private float ease(float current, float target, float time) {
        if (Math.abs(target - current) < .005f) return target;
        return target + (current - target) * (float) Math.exp(-elapsedMs / time);
    }

    private Info infoAt(int x, int z) {
        Integer layer = terrainY();
        if (showsCurrentTerrain() && minecraft.level.hasChunk(x >> 4, z >> 4)) {
            if (tick == liveProbeTick && x == liveProbeX && z == liveProbeZ) return liveInfo;
            int y = layer == null ? visibleSurfaceHeight(x, z) : layer;
            var biome = minecraft.level.getBiome(biomeProbe.set(x, y, z)).unwrapKey();
            liveProbeTick = tick;
            liveProbeX = x;
            liveProbeZ = z;
            return liveInfo = new Info(y, biome.isEmpty() ? null : biome.get().identifier().toString());
        }
        var key = new ProbeKey(x >> 4, z >> 4, layer);
        var view = renderer.view();
        if (!key.equals(probeKey)) savedInfo = null;
        if (view != null && view.ready() && probing == null
                && (!key.equals(probeKey) || savedInfo == null && tick >= nextProbe)) {
            probeKey = key;
            nextProbe = tick + 15;
            var task = view.probe(key.x, key.z, layer);
            if (task.isDone()) savedInfo = task.getNow(null);
            else probing = task;
        }
        return savedInfo;
    }

    private int visibleSurfaceHeight(int x, int z) {
        var level = minecraft.level;
        int y = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
        for (; y >= level.getMinY(); y--) {
            var state = level.getBlockState(biomeProbe.set(x, y, z));
            if (!state.getFluidState().isEmpty()) return y + 1;
            if (state.getRenderShape() != RenderShape.MODEL) continue;
            if (state.is(BlockTags.LEAVES) || state.blocksMotion() || state.is(Blocks.SNOW)
                    || state.getBlock() instanceof SlabBlock) return y + 1;
        }
        return level.getMinY();
    }

    private void drawContent(GuiGraphicsExtractor gui, Viewport v, float ui, float side, Marker hovered, Settings s) {
        if (source == null) return;
        boolean activeTerrain = showsCurrentTerrain();
        float delta = minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(true);
        if (activeTerrain) {
            renderer.radar(gui, v, Math.clamp(ui * 1.25f, .65f, 1.3f), delta, s);
            renderer.navigation(gui, v, ui, minecraft.player.getPosition(delta), terrainY());
            gui.nextStratum();
        }
        for (Marker mark : visibleMarks) {
            if (mark != hovered) renderer.marker(gui, mark, v.screenX(mark.x + .5), v.screenY(mark.z + .5), side, s.markerOpacity, false);
        }
        if (hovered != null) {
            gui.nextStratum();
            renderer.marker(gui, hovered, v.screenX(hovered.x + .5), v.screenY(hovered.z + .5), side, s.markerOpacity, true);
        }
        if (activeTerrain && s.worldMapPlayer && s.playerMarker != PlayerMarker.OFF) {
            var player = minecraft.player.getPosition(delta);
            float x = v.screenX(player.x), y = v.screenY(player.z);
            if (x >= 0 && x < v.width() && y >= 0 && y < v.height()) {
                gui.nextStratum();
                renderer.player(gui, x, y, 1.45f * ui, s, delta);
            }
        }
    }

    private void collectVisibleMarkers(Viewport v, float side, Settings s) {
        visibleMarks.clear();
        if (source == null || source.world() == null || s.markerOpacity == 0) return;
        var config = WexSenseClient.config();
        Integer layer = terrainY();
        if (s.worldMapDeaths && s.showDeaths(source.world())) {
            collectVisibleMarkers(v, config.deaths(), side, layer);
        }
        if (s.worldMapWaypoints && s.waypoints) {
            collectVisibleMarkers(v, config.waypoints(), side, layer);
        }
    }

    private void collectVisibleMarkers(Viewport v, List<? extends Marker> marks, float side, Integer layer) {
        int count = 0;
        for (Marker mark : marks) {
            if (!mark.enabled || !source.world().equals(mark.world) || !source.dimension().equals(mark.dimension)
                    || layer != null && Math.abs((long) layer - mark.y) > 6) continue;
            float x = v.screenX(mark.x + .5), y = v.screenY(mark.z + .5);
            if (x < -side || x > v.width() + side || y < -side || y > v.height() + side) continue;
            visibleMarks.add(mark);
            if (++count >= 256) break;
        }
    }

    private Marker markerUnderPointer(Viewport v, float side, double x, double y) {
        for (int i = visibleMarks.size() - 1; i >= 0; i--) {
            Marker mark = visibleMarks.get(i);
            if (WorldMapRenderer.markerContains(mark, side, x - v.screenX(mark.x + .5), y - v.screenY(mark.z + .5))) return mark;
        }
        return null;
    }

    private Marker pickMarker(Viewport v, double x, double y) {
        float side = 27 * ui(v);
        collectVisibleMarkers(v, side, WexSenseClient.config().active());
        return markerUnderPointer(v, side, x, y);
    }

    private String markerName(Marker mark) {
        if (mark instanceof Waypoint waypoint) return waypoint.name;
        var death = (DeathMark) mark;
        var dates = MarkerScreens.dateFormatter(minecraft.getLanguageManager().getSelected());
        return MenuScreen.text("deaths.entry", dates.format(java.time.Instant.ofEpochMilli(death.time)), MarkerScreens.reason(death)).getString();
    }

    private Tool drawTools(GuiGraphicsExtractor gui, Viewport v, float ui, float mx, float my) {
        Tool hovered = toolAt(v, mx, my);
        for (Tool tool : TOOLS) {
            Rect r = toolRect(v, tool);
            boolean active = tool == Tool.CAVE && caveY != null || tool == Tool.WORLDS && panel == Panel.WORLDS
                    || tool == Tool.COORDS && panel == Panel.COORDS || tool == Tool.SETTINGS && panel == Panel.SETTINGS;
            renderer.glassPlate(gui, r.x, r.y, r.w, r.h, r.w * .36f, active ? ACTIVE : hovered == tool ? HOVER : PLATE);
            boolean available = tool != Tool.IN || camera.targetZoom() < WorldMapCamera.MAX_ZOOM;
            available &= tool != Tool.OUT || camera.targetZoom() > WorldMapCamera.MIN_ZOOM;
            renderer.icon(gui, tool.texture, r.x + r.w * .5f, r.y + r.h * .5f, r.w * .72f,
                    available ? active ? SELECTED : INK : 0xff777980);
        }
        return hovered;
    }

    private static Rect toolRect(Viewport v, Tool tool) {
        float ui = ui(v), side = 63 * ui, step = 83 * ui, inset = 10 * ui;
        return new Rect(inset, v.height() - inset - side - (TOOLS.length - 1 - tool.ordinal()) * step, side, side);
    }

    private static Tool toolAt(Viewport v, double x, double y) {
        for (Tool tool : TOOLS) if (toolRect(v, tool).has(x, y)) return tool;
        return null;
    }

    private static boolean mapPointer(Viewport v, double x, double y) {
        return toolAt(v, x, y) == null && (!WexSenseClient.config().active().compass || !WorldMapRenderer.overCompass(x, y, ui(v)));
    }

    private void tooltip(GuiGraphicsExtractor gui, Viewport v, float ui, String message, float x, float y, boolean interactive) {
        if (message.isBlank()) return;
        if (interactive) gui.requestCursor(CursorTypes.POINTING_HAND);
        gui.nextStratum();
        float size = 19 * ui, pad = 12 * ui, h = 36 * ui;
        String text = fit(message, size, v.width() - 4 * pad);
        float w = renderer.textWidth(text, size) + pad * 2;
        x = Math.clamp(x, pad, Math.max(pad, v.width() - w - pad));
        y = Math.clamp(y, pad, Math.max(pad, v.height() - h - pad));
        renderer.glassPlate(gui, x, y, w, h, 11 * ui, PLATE);
        renderer.text(gui, text, x + pad, y + (h - 1.14f * size) * .5f, size, INK);
    }

    private String fit(String value, float size, float maxWidth) {
        if (renderer.textWidth(value, size) <= maxWidth) return value;
        int low = 0, high = value.codePointCount(0, value.length());
        while (low < high) {
            int mid = (low + high + 1) / 2;
            String shortened = value.substring(0, value.offsetByCodePoints(0, mid)) + "…";
            if (renderer.textWidth(shortened, size) <= maxWidth) low = mid;
            else high = mid - 1;
        }
        return value.substring(0, value.offsetByCodePoints(0, low)) + "…";
    }

    private Rect panelRect(Viewport v) {
        float ui = ui(v);
        if (panel == Panel.MARKER) {
            float w, h;
            if (contextMarker == null) {
                int grid = WexSenseClient.config().active().worldMapPreviewGrid;
                w = renderer.textWidth(text("chunk_preview", grid, grid).getString(), 20 * ui);
                if (showsCurrentTerrain()) w = Math.max(w, renderer.textWidth(text("create_marker").getString(), 20 * ui));
                w += 32 * ui;
                h = (showsCurrentTerrain() ? 82 : 46) * ui;
            } else {
                w = 0;
                for (MarkerAction action : MARKER_ACTIONS) {
                    w = Math.max(w, renderer.textWidth(action.label(contextMarker).getString(), 20 * ui));
                }
                w += 32 * ui;
                h = (10 + MARKER_ACTIONS.length * 36) * ui;
            }
            w = Math.min(v.width() - 12, w);
            return new Rect(Math.min(markerMenuX, v.width() - w - 6), Math.min(markerMenuY, v.height() - h - 6), w, h);
        }
        float h = (panel == Panel.WORLDS ? 66 + Math.max(1, visibleWorlds(v)) * 55 : panel == Panel.COORDS ? 161 : 343) * ui;
        Tool tool = panel == Panel.WORLDS ? Tool.WORLDS : panel == Panel.COORDS ? Tool.COORDS : Tool.SETTINGS;
        Rect anchor = toolRect(v, tool);
        float left = anchor.x + anchor.w + 13 * ui;
        float width = Math.max(panel == Panel.COORDS ? 370 : 255, renderer.textWidth(panelTitle(), 24) + 63);
        if (panel == Panel.WORLDS) width = Math.max(width, worldPanelWidth);
        if (panel == Panel.SETTINGS) {
            for (String key : SWITCH_KEYS) width = Math.max(width, renderer.textWidth(text("setting." + key).getString(), 20) + 90);
            width = Math.max(width, renderer.textWidth(text("setting.preview_grid").getString(), 20) + 110);
        }
        float w = Math.min(width * ui, v.width() - left - 10 * ui);
        float top = panel == Panel.SETTINGS ? anchor.y : anchor.y + anchor.h - h;
        return new Rect(left, Math.clamp(top, 68 * ui, Math.max(68 * ui, v.height() - h - 10 * ui)), w, h);
    }

    private String panelTitle() { return text("panel." + panel.name().toLowerCase(java.util.Locale.ROOT)).getString(); }
    private static String worldName(Source world) { return world.world() == null ? text("unnamed", world.label()).getString() : world.label(); }

    private static final String[] SWITCH_KEYS = {"waypoints", "deaths", "player", "trail", "chunk_grid"};

    private int visibleWorlds(Viewport v) {
        int max = Math.min(8, Math.max(1, (int) ((v.height() / ui(v) - 160) / 55)));
        return Math.min(max, worlds.size());
    }

    private static Rect row(Rect box, float ui, int index, float h) {
        return new Rect(box.x + 10 * ui, box.y + (49 + (h + 4) * index) * ui, box.w - 20 * ui, h * ui);
    }

    private void drawPanel(GuiGraphicsExtractor gui, Viewport v, float ui, float mx, float my) {
        Rect box = panelRect(v);
        if (panel == Panel.MARKER) {
            drawMarkerMenu(gui, v, box, ui, mx, my);
            return;
        }
        renderer.glassPlate(gui, box.x, box.y, box.w, box.h, 21 * ui, POPUP);
        renderer.text(gui, fit(panelTitle(), 24 * ui, box.w - 62 * ui), box.x + 16 * ui, box.y + 13 * ui, 24 * ui, INK);
        Rect close = closeBox(box, ui);
        if (close.has(mx, my)) renderer.glassPlate(gui, close.x, close.y, close.w, close.h, 9 * ui, HOVER);
        renderer.icon(gui, CLOSE, close.x + close.w / 2, close.y + close.h / 2, 18 * ui, SECONDARY);
        switch (panel) {
            case SETTINGS -> {
                var s = WexSenseClient.config().active();
                setting(gui, row(box, ui, 0, 43), ui, mx, my, 0, s.worldMapWaypoints);
                setting(gui, row(box, ui, 1, 43), ui, mx, my, 1, s.worldMapDeaths);
                setting(gui, row(box, ui, 2, 43), ui, mx, my, 2, s.worldMapPlayer);
                setting(gui, row(box, ui, 3, 43), ui, mx, my, 3, s.worldMapTrail);
                setting(gui, row(box, ui, 4, 43), ui, mx, my, 4, s.worldMapChunkGrid);
                previewGrid(gui, row(box, ui, 5, 43), ui, mx, my, s.worldMapPreviewGrid);
            }
            case COORDS -> {
                Rect input = row(box, ui, 0, 43);
                renderer.glassPlate(gui, input.x, input.y, input.w, input.h, 10 * ui, PLATE);
                if (input.has(mx, my)) gui.requestCursor(CursorTypes.IBEAM);
                coordinates.draw(gui, renderer, input.x + 12 * ui, input.y, input.w - 24 * ui, input.h, 22 * ui);
                Rect go = goBox(box, ui);
                panelButton(gui, go, ui, mx, my, text("go").getString());
                if (coordinateError != null) renderer.text(gui, fit(coordinateError.getString(), 16 * ui, go.x - box.x - 28 * ui),
                        box.x + 15 * ui, box.y + 118 * ui, 16 * ui, 0xffff9c9c);
            }
            case WORLDS -> {
                if (worlds.isEmpty()) {
                    String status = text(discovering != null ? "loading" : "no_worlds").getString();
                    renderer.text(gui, fit(status, 19 * ui, box.w - 32 * ui), box.x + 16 * ui, box.y + 63 * ui, 19 * ui, SECONDARY);
                }
                for (int i = 0; i < visibleWorlds(v); i++) {
                    Source entry = worlds.get(i + firstWorld(v));
                    Rect line = row(box, ui, i, 51);
                    boolean selected = source != null && source.path().equals(entry.path());
                    renderer.glassPlate(gui, line.x, line.y, line.w, line.h, 11 * ui, selected ? ACTIVE : line.has(mx, my) ? HOVER : PLATE);
                    renderer.text(gui, fit(worldName(entry), 19 * ui, line.w - 22 * ui), line.x + 11 * ui, line.y + 6 * ui, 19 * ui, INK);
                    renderer.text(gui, fit(dimensionName(entry.dimension()), 16 * ui, line.w - 22 * ui), line.x + 11 * ui,
                            line.y + 28 * ui, 16 * ui, selected ? SELECTED : SECONDARY);
                }
            }
            default -> { }
        }
    }

    private static Rect markerRow(Rect box, float ui, MarkerAction action) {
        return contextRow(box, ui, action.ordinal());
    }

    private static Rect contextRow(Rect box, float ui, int index) {
        return new Rect(box.x + 5 * ui, box.y + (5 + index * 36) * ui, box.w - 10 * ui, 36 * ui);
    }

    private void drawMarkerMenu(GuiGraphicsExtractor gui, Viewport v, Rect box, float ui, float mx, float my) {
        Marker mark = contextMarker;
        renderer.glassPlate(gui, box.x, box.y, box.w, box.h, 15 * ui, POPUP);
        if (mark == null) {
            boolean current = showsCurrentTerrain();
            int grid = WexSenseClient.config().active().worldMapPreviewGrid;
            if (current) drawContextRow(gui, contextRow(box, ui, 0), ui, mx, my, text("create_marker"));
            drawContextRow(gui, contextRow(box, ui, current ? 1 : 0), ui, mx, my, text("chunk_preview", grid, grid));
            return;
        }
        Component unavailable = MarkerScreens.teleportUnavailable(minecraft, mark);
        Rect blocked = null;
        for (MarkerAction action : MARKER_ACTIONS) {
            Rect row = markerRow(box, ui, action);
            boolean enabled = action != MarkerAction.TELEPORT || unavailable == null;
            if (row.has(mx, my)) {
                if (enabled) {
                    renderer.glassPlate(gui, row.x, row.y, row.w, row.h, 9 * ui, HOVER);
                    gui.requestCursor(CursorTypes.POINTING_HAND);
                } else blocked = row;
            }
            int color = enabled ? action == MarkerAction.DELETE ? 0xfff2aeb2 : INK : 0xff8a8b92;
            renderer.text(gui, fit(action.label(mark).getString(), 20 * ui, box.w - 32 * ui), box.x + 16 * ui,
                    row.y + (row.h - 23 * ui) * .5f, 20 * ui, color);
        }
        if (blocked != null) tooltip(gui, v, ui, unavailable.getString(), box.x + box.w + 8 * ui, blocked.y, false);
    }

    private void drawContextRow(GuiGraphicsExtractor gui, Rect row, float ui, float mx, float my, Component label) {
        if (row.has(mx, my)) {
            renderer.glassPlate(gui, row.x, row.y, row.w, row.h, 9 * ui, HOVER);
            gui.requestCursor(CursorTypes.POINTING_HAND);
        }
        renderer.text(gui, fit(label.getString(), 20 * ui, row.w - 22 * ui), row.x + 11 * ui,
                row.y + (row.h - 23 * ui) * .5f, 20 * ui, INK);
    }

    private static Rect closeBox(Rect box, float ui) { return new Rect(box.x + box.w - 39 * ui, box.y + 9 * ui, 29 * ui, 29 * ui); }

    private Rect goBox(Rect box, float ui) {
        float w = Math.max(96 * ui, renderer.textWidth(text("go").getString(), 19 * ui) + 29 * ui);
        return new Rect(box.x + box.w - w - 10 * ui, box.y + 107 * ui, w, 42 * ui);
    }

    private void panelButton(GuiGraphicsExtractor gui, Rect r, float ui, float mx, float my, String label) {
        renderer.glassPlate(gui, r.x, r.y, r.w, r.h, 12 * ui, r.has(mx, my) ? HOVER : ACTIVE);
        float size = 19 * ui;
        renderer.text(gui, label, r.x + (r.w - renderer.textWidth(label, size)) * .5f, r.y + (r.h - size * 1.14f) * .5f, size, INK);
    }

    private void setting(GuiGraphicsExtractor gui, Rect r, float ui, float mx, float my, int index, boolean on) {
        renderer.glassPlate(gui, r.x, r.y, r.w, r.h, 11 * ui, r.has(mx, my) ? HOVER : PLATE);
        String title = text("setting." + SWITCH_KEYS[index]).getString();
        renderer.text(gui, fit(title, 20 * ui, r.w - 66 * ui), r.x + 11 * ui, r.y + 11 * ui, 20 * ui, INK);
        float w = 38 * ui, h = 21 * ui, x = r.x + r.w - w - 10 * ui, y = r.y + (r.h - h) / 2;
        float target = on ? 1 : 0;
        float progress = Float.isNaN(switchProgress[index]) ? target : ease(switchProgress[index], target, 64);
        switchProgress[index] = progress;
        renderer.glassPlate(gui, x, y, w, h, h / 2, ARGB.srgbLerp(progress, ACTIVE, SWITCH_ON));
        renderer.plate(gui, x + (3 + 17 * progress) * ui, y + 3 * ui, 15 * ui, 15 * ui, 8 * ui,
                ARGB.srgbLerp(progress, SECONDARY, INK));
    }

    private void previewGrid(GuiGraphicsExtractor gui, Rect r, float ui, float mx, float my, int grid) {
        renderer.glassPlate(gui, r.x, r.y, r.w, r.h, 11 * ui, r.has(mx, my) ? HOVER : PLATE);
        if (r.has(mx, my) || previewGridDragging) gui.requestCursor(CursorTypes.POINTING_HAND);
        float size = 20 * ui, inset = 11 * ui;
        String value = grid + " × " + grid;
        float valueWidth = renderer.textWidth(value, size);
        String title = fit(text("setting.preview_grid").getString(), size, r.w - 3 * inset - valueWidth);
        renderer.text(gui, title, r.x + inset, r.y + 4 * ui, size, INK);
        renderer.text(gui, value, r.x + r.w - inset - valueWidth, r.y + 4 * ui, size, SELECTED);
        Rect track = previewGridTrack(r, ui);
        renderer.plate(gui, track.x, track.y, track.w, track.h, track.h * .5f, ACTIVE);
        float progress = (grid - Settings.MIN_PREVIEW_GRID) / (float) (Settings.MAX_PREVIEW_GRID - Settings.MIN_PREVIEW_GRID);
        float knob = 10 * ui, knobX = track.x + (track.w - knob) * progress;
        renderer.plate(gui, knobX, track.y + (track.h - knob) * .5f, knob, knob, knob * .5f, INK);
    }

    private static Rect previewGridTrack(Rect r, float ui) {
        return new Rect(r.x + 16 * ui, r.y + 32 * ui, r.w - 32 * ui, 3 * ui);
    }

    private void updatePreviewGrid(Viewport v, double x) {
        float ui = ui(v);
        Rect track = previewGridTrack(row(panelRect(v), ui, 5, 43), ui);
        double progress = Math.clamp((x - track.x) / track.w, 0, 1);
        int grid = Settings.MIN_PREVIEW_GRID + (int) Math.round(progress * (Settings.MAX_PREVIEW_GRID - Settings.MIN_PREVIEW_GRID));
        var config = WexSenseClient.config();
        if (config.active().worldMapPreviewGrid == grid) return;
        config.active().worldMapPreviewGrid = grid;
        config.saveSettings();
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double x = event.x() * dpi(), y = event.y() * dpi();
        Viewport v = viewport();
        boolean middle = event.button() == InputConstants.MOUSE_BUTTON_MIDDLE;
        if (!middle) deletion.clear();
        if (preview != null) {
            if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && preview.click(v, ui(v), x, y)) closePreview();
            return true;
        }
        if (event.button() == InputConstants.MOUSE_BUTTON_RIGHT && (panel == Panel.NONE || panel == Panel.MARKER) && mapPointer(v, x, y)) {
            Marker mark = pickMarker(v, x, y);
            if (mark == null) {
                int bx = floorBlock(v.worldX(x)), bz = floorBlock(v.worldZ(y));
                Info info = showsCurrentTerrain() ? infoAt(bx, bz) : null;
                Integer layer = terrainY();
                int by = layer != null ? layer : info != null && info.y() != null ? info.y()
                        : Double.isFinite(cursorHeight) ? (int) Math.round(cursorHeight) : minecraft.player.getBlockY();
                markerPosition = new BlockPos(bx, by, bz);
            }
            contextMarker = mark;
            markerMenuX = (float) x;
            markerMenuY = (float) y;
            setPanel(Panel.MARKER);
            return true;
        }
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT && !middle) return false;
        if (middle) {
            Marker mark = panel == Panel.NONE && mapPointer(v, x, y) && WexSenseClient.config().active().smartWheel
                    ? pickMarker(v, x, y) : null;
            if (deletion.press(mark, System.nanoTime()) && WexSenseClient.config().removeMarker(mark)) return true;
        }
        Tool tool = toolAt(v, x, y);
        if (tool != null) {
            if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) use(tool, v);
        } else if (panel != Panel.NONE) {
            if (panel == Panel.COORDS && event.button() == InputConstants.MOUSE_BUTTON_LEFT
                    && row(panelRect(v), ui(v), 0, 43).has(x, y)) {
                coordinates.press(renderer, x, event.hasShiftDown(), doubleClick);
                return true;
            }
            if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) clickPanel(v, x, y);
        } else if (mapPointer(v, x, y)) {
            dragging = true;
        }
        return true;
    }

    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (preview != null) {
            if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
                if (previewCursorWrapped) {
                    previewCursorWrapped = false;
                    return true;
                }
                int dpi = dpi();
                double scale = dpi / ui(viewport());
                boolean shift = InputConstants.isKeyDown(minecraft.getWindow(), InputConstants.KEY_LSHIFT)
                        || InputConstants.isKeyDown(minecraft.getWindow(), InputConstants.KEY_RSHIFT);
                if (preview.drag(dx * scale, dy * scale, shift)) {
                    wrapPreviewCursor(event.x(), event.y());
                }
            }
            return true;
        }
        if (previewGridDragging && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            updatePreviewGrid(viewport(), event.x() * dpi());
            return true;
        }
        if (!dragging) {
            return coordinates != null && coordinates.drag(renderer, event.x() * dpi());
        }
        if (dx != 0 || dy != 0) deletion.clear();
        centerWhenReady = false;
        camera.drag(dx * dpi(), dy * dpi());
        return true;
    }

    private void wrapPreviewCursor(double guiX, double guiY) {
        var window = minecraft.getWindow();
        int width = window.getScreenWidth(), height = window.getScreenHeight();
        if (width < 3 || height < 3) return;
        // GLFW wants window coordinates, not the framebuffer pixels used to draw the map.
        double x = guiX * width / window.getGuiScaledWidth();
        double y = guiY * height / window.getGuiScaledHeight();
        double wrappedX = x <= 0 ? width - 2 : x >= width - 1 ? 1 : x;
        double wrappedY = y <= 0 ? height - 2 : y >= height - 1 ? 1 : y;
        if (wrappedX == x && wrappedY == y) return;
        previewCursorWrapped = true;
        GLFW.glfwSetCursorPos(window.handle(), wrappedX, wrappedY);
    }

    @Override public boolean mouseReleased(MouseButtonEvent event) {
        if (preview != null) { previewCursorWrapped = false; preview.release(); return true; }
        if (previewGridDragging) {
            previewGridDragging = false;
            return true;
        }
        boolean wasDragging = dragging;
        dragging = false;
        return wasDragging || coordinates != null && coordinates.release();
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (!Double.isFinite(vertical) || vertical == 0) return false;
        deletion.clear();
        boolean control = InputConstants.isKeyDown(minecraft.getWindow(), InputConstants.KEY_LCONTROL)
                || InputConstants.isKeyDown(minecraft.getWindow(), InputConstants.KEY_RCONTROL);
        int slice = control ? sliceScroll(vertical, minecraft.options.mouseWheelSensitivity().get()) : 0;
        if (preview != null) { preview.scroll(vertical, slice); return true; }
        Viewport v = viewport();
        if (panel == Panel.WORLDS) worldScroll = Math.clamp(worldScroll - (int) Math.signum(vertical) * 2, 0, Math.max(0, worlds.size() - visibleWorlds(v)));
        if (panel != Panel.NONE) return true;
        if (caveY != null && slice != 0) changeCave(caveY + slice);
        else camera.zoom(v, x * dpi(), y * dpi(), vertical > 0);
        return true;
    }

    static int sliceScroll(double vertical, double sensitivity) {
        // Minecraft scales the screen event by wheel sensitivity before dispatching it.
        int notches = Math.max(1, (int) Math.round(Math.abs(vertical) / sensitivity));
        return vertical > 0 ? notches : -notches;
    }

    @Override public boolean keyPressed(KeyEvent event) {
        deletion.clear();
        int key = event.key();
        if (preview != null) {
            if (key == InputConstants.KEY_ESCAPE || WexSenseClient.matchesWorldMapKey(event)) closePreview();
            else preview.key(key);
            return true;
        }
        if (key == InputConstants.KEY_ESCAPE && panel != Panel.NONE) {
            setPanel(Panel.NONE);
            return true;
        }
        if (coordinates != null) {
            if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER) { centerOnInput(); return true; }
            if (coordinates.keyPressed(event)) return true;
        }
        if (WexSenseClient.matchesWorldMapKey(event)) { onClose(); return true; }
        if (caveY != null && (key == InputConstants.KEY_PAGEUP || key == InputConstants.KEY_PAGEDOWN)) {
            changeCave(caveY + (key == InputConstants.KEY_PAGEUP ? FLOOR_STEP : -FLOOR_STEP));
            return true;
        }
        return super.keyPressed(event);
    }

    @Override public boolean charTyped(net.minecraft.client.input.CharacterEvent event) {
        return coordinates != null && coordinates.charTyped(event);
    }

    private void use(Tool tool, Viewport v) {
        switch (tool) {
            case IN, OUT -> camera.zoom(v, v.width() * .5, v.height() * .5, tool == Tool.IN);
            case PLAYER -> {
                if (!showsCurrentTerrain()) switchSource(WexSenseClient.terrain().mapSource());
                recenter();
            }
            case CAVE -> changeCave(caveY == null ? (showsCurrentTerrain() ? minecraft.player.getBlockY() : 64) : null);
            case SETTINGS -> setPanel(panel == Panel.SETTINGS ? Panel.NONE : Panel.SETTINGS);
            case COORDS -> setPanel(panel == Panel.COORDS ? Panel.NONE : Panel.COORDS);
            case WORLDS -> {
                setPanel(panel == Panel.WORLDS ? Panel.NONE : Panel.WORLDS);
                if (panel == Panel.WORLDS) discoverWorlds();
            }
        }
    }

    private void clickPanel(Viewport v, double x, double y) {
        Rect box = panelRect(v);
        float ui = ui(v);
        if (!box.has(x, y) || panel != Panel.MARKER && closeBox(box, ui).has(x, y)) { setPanel(Panel.NONE); return; }
        switch (panel) {
            case SETTINGS -> {
                var config = WexSenseClient.config();
                var s = config.active();
                if (row(box, ui, 0, 43).has(x, y)) s.worldMapWaypoints = !s.worldMapWaypoints;
                else if (row(box, ui, 1, 43).has(x, y)) s.worldMapDeaths = !s.worldMapDeaths;
                else if (row(box, ui, 2, 43).has(x, y)) s.worldMapPlayer = !s.worldMapPlayer;
                else if (row(box, ui, 3, 43).has(x, y)) {
                    boolean enabled = !s.worldMapTrail;
                    if (showsCurrentTerrain()) {
                        WexSenseClient.navigation().setTrailEnabled(minecraft, enabled);
                        return;
                    }
                    s.worldMapTrail = enabled;
                } else if (row(box, ui, 4, 43).has(x, y)) s.worldMapChunkGrid = !s.worldMapChunkGrid;
                else if (row(box, ui, 5, 43).has(x, y)) {
                    previewGridDragging = true;
                    updatePreviewGrid(v, x);
                    return;
                } else return;
                config.saveSettings();
            }
            case COORDS -> {
                if (goBox(box, ui).has(x, y)) centerOnInput();
            }
            case WORLDS -> {
                for (int i = 0; i < visibleWorlds(v); i++) {
                    if (row(box, ui, i, 51).has(x, y)) {
                        switchSource(worlds.get(firstWorld(v) + i));
                        setPanel(Panel.NONE);
                        break;
                    }
                }
            }
            case MARKER -> useMarkerMenu(box, ui, x, y);
            default -> { }
        }
    }

    private void useMarkerMenu(Rect box, float ui, double x, double y) {
        Marker mark = contextMarker;
        if (mark == null) {
            boolean current = showsCurrentTerrain();
            if (current && contextRow(box, ui, 0).has(x, y)) {
                minecraft.gui.setScreen(MarkerScreens.createAt(this, markerPosition));
            } else if (contextRow(box, ui, current ? 1 : 0).has(x, y)) {
                int chunkX = markerPosition.getX() >> 4, chunkZ = markerPosition.getZ() >> 4;
                int grid = WexSenseClient.config().active().worldMapPreviewGrid;
                preview = new ChunkPreviewPanel(chunkX, chunkZ, minecraft.player.getBlockY(), grid,
                        WexSenseClient.terrain().previewChunks(source, chunkX, chunkZ, grid));
                setPanel(Panel.NONE);
            }
            return;
        }
        if (!MarkerScreens.saved(mark)) {
            setPanel(Panel.NONE);
            return;
        }
        for (MarkerAction action : MARKER_ACTIONS) {
            if (!markerRow(box, ui, action).has(x, y)) continue;
            switch (action) {
                case EDIT -> minecraft.gui.setScreen(MarkerScreens.editFromMap(minecraft, this, mark));
                case PIN -> {
                    WexSenseClient.config().saveMarker(mark, mark.enabled, !mark.pinned);
                    setPanel(Panel.NONE);
                }
                case COPY -> {
                    minecraft.keyboardHandler.setClipboard(mark.x + " " + mark.y + " " + mark.z);
                    setPanel(Panel.NONE);
                }
                case TELEPORT -> MarkerScreens.teleport(minecraft, mark.world, mark.dimension, mark.x, mark.y, mark.z);
                case DELETE -> minecraft.gui.setScreen(MarkerScreens.deleteFromMap(minecraft, this, mark));
            }
            return;
        }
    }

    private void setPanel(Panel next) {
        deletion.clear();
        panel = next;
        if (next != Panel.MARKER) contextMarker = null;
        dragging = false;
        coordinates = null;
        coordinateError = null;
        if (panel != Panel.COORDS) return;
        Viewport v = viewport();
        coordinates = new MapCoordinateField(font, text("panel.coords"), floorBlock(v.x()) + " "
                + (caveY == null ? minecraft.player.getBlockY() : caveY) + " " + floorBlock(v.z()));
    }

    private void centerOnInput() {
        int[] target = parseCoordinates(coordinates.getValue());
        if (target == null) { coordinateError = text("invalid"); return; }
        move(target[0] + .5, target[target.length - 1] + .5);
        if (caveY != null && target.length == 3) changeCave(target[1]);
        setPanel(Panel.NONE);
    }

    static int[] parseCoordinates(String text) {
        String[] parts = text.strip().split("[\\s,;]+");
        if (parts.length != 2 && parts.length != 3) return null;
        int[] values = new int[parts.length];
        try {
            for (int i = 0; i < parts.length; i++) values[i] = Integer.parseInt(parts[i]);
        } catch (NumberFormatException invalid) { return null; }
        if (Math.abs((long) values[0]) > WORLD_LIMIT || Math.abs((long) values[values.length - 1]) > WORLD_LIMIT) return null;
        return values;
    }

    private void discoverWorlds() {
        if (discovering != null) return;
        worldScroll = 0;
        List<Source> known = new ArrayList<>();
        var config = WexSenseClient.config();
        for (Waypoint point : config.waypoints()) known.add(archive.source(point.world, point.dimension, WorldArchive.label(point.world)));
        for (DeathMark death : config.deaths()) known.add(archive.source(death.world, death.dimension, WorldArchive.label(death.world)));
        discovering = archive.catalog(WexSenseClient.terrain().mapSource(), known, minecraft.getLevelSource().getBaseDir());
    }

    private int firstWorld(Viewport v) { return Math.min(worldScroll, Math.max(0, worlds.size() - visibleWorlds(v))); }

    private void switchSource(Source next) {
        if (next == null || source != null && source.path().equals(next.path())) return;
        saveView();
        source = next;
        renderer.open(archive, source);
        resetProbe();
        restoreView(false);
    }

    private void restoreView(boolean opening) {
        centerWhenReady = false;
        boolean active = showsCurrentTerrain();
        caveY = null;
        playerLayer = active ? layerAtPlayer() : "minecraft:the_nether".equals(source.dimension()) ? 64 : null;
        var saved = WexSenseClient.config().active().mapView(mapViewKey());
        if (saved != null) {
            camera.restore(saved);
            if (opening && minecraft.player != null) camera.move(minecraft.player.getX(), minecraft.player.getZ(), true);
            return;
        }
        // A new source starts at the default zoom, independently of the previous source.
        camera.restore(new MapView(0, 0, WorldMapCamera.DEFAULT_ZOOM, null));
        if (active && minecraft.player != null) move(minecraft.player.getX(), minecraft.player.getZ());
        else if (source.world() != null) {
            Marker mark = WexSenseClient.config().pinnedMarker(source.world());
            if (mark != null && source.dimension().equals(mark.dimension)) move(mark.x + .5, mark.z + .5);
            else centerAfterIndex();
        } else centerAfterIndex();
    }

    private void centerAfterIndex() {
        move(0, 0);
        centerWhenReady = true;
    }

    private void changeCave(Integer y) {
        y = clampCave(y);
        if (Objects.equals(caveY, y)) return;
        caveY = y;
        resetProbe();
    }

    private Integer clampCave(Integer y) {
        if (y == null) return null;
        return showsCurrentTerrain() && minecraft.level != null
                ? Math.clamp(y, minecraft.level.getMinY(), minecraft.level.getMaxY()) : Math.clamp(y, -2032, 2031);
    }

    private void resetProbe() { probeKey = null; savedInfo = null; probing = null; liveProbeTick = -1; }

    private Integer layerAtPlayer() {
        var player = minecraft.player;
        return player == null ? null
                : WexSenseClient.terrain().playerLayer(player.getBlockX(), player.getBlockY(), player.getBlockZ());
    }

    private void recenter() {
        if (minecraft.player != null) {
            move(minecraft.player.getX(), minecraft.player.getZ());
            playerLayer = layerAtPlayer();
            if (caveY != null) changeCave(minecraft.player.getBlockY());
            resetProbe();
        }
    }

    private void move(double x, double z) {
        centerWhenReady = false;
        Viewport v = viewport();
        camera.move(x, z, previousFrame == 0 || Math.abs(x - v.x()) * v.zoom() > v.width() * 1.5
                || Math.abs(z - v.z()) * v.zoom() > v.height() * 1.5);
    }

    private static int floorBlock(double coordinate) { return (int) Math.floor(coordinate); }

    private static String dimensionName(String id) {
        return switch (id) {
            case "minecraft:overworld" -> text("overworld").getString();
            case "minecraft:the_nether" -> text("nether").getString();
            case "minecraft:the_end" -> text("end").getString();
            default -> id;
        };
    }

    static Component text(String key, Object... args) { return Component.translatable("wexsensemap.world_map." + key, args); }
    static Identifier icon(String name) { return WexSenseClient.id("textures/gui/sprites/world_map/" + name + ".png"); }

    private String mapViewKey() { return source.path().getFileName().toString(); }

    public void saveView() {
        if (source == null || centerWhenReady) return;
        var config = WexSenseClient.config();
        if (config.active().rememberMapView(mapViewKey(), camera.savedView(null))) config.saveSettings();
    }

    private void closePreview() {
        if (preview == null) return;
        preview.close();
        preview = null;
        previewCursorWrapped = false;
    }

    @Override public void removed() {
        deletion.clear();
        closePreview();
        saveView();
        if (renderer != null) renderer.close();
    }
    @Override public void onClose() { minecraft.gui.setScreen(parent); }
}
