package ru.wexsense.client;

import net.fabricmc.api.ClientModInitializer;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.fabricmc.fabric.api.resource.v1.reloader.ResourceReloaderKeys;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import ru.wexsense.client.config.ConfigStore;
import ru.wexsense.client.config.ConfigStore.DeathMark;
import ru.wexsense.client.config.ConfigStore.Waypoint;
import ru.wexsense.client.gui.SettingsScreen;
import ru.wexsense.client.gui.WorldMapScreen;
import ru.wexsense.client.map.Navigation;
import ru.wexsense.client.map.TerrainMap;
import ru.wexsense.client.map.WorldArchive;
import ru.wexsense.client.render.BackdropCopy;
import ru.wexsense.client.render.ChunkPreviewRenderer;
import ru.wexsense.client.render.HudText;
import ru.wexsense.client.render.MinimapHud;

import java.math.BigInteger;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;

public final class WexSenseClient implements ClientModInitializer {
    public static final String ID = "wexsensemap";
    private static final Pattern NUMERIC_WAYPOINT_NAME = Pattern.compile("[0-9]+");
    private static ConfigStore store;
    private static TerrainMap terrain;
    private static Navigation navigation;
    private static MinimapHud hud;
    private static ClientLevel observed;
    private static String scope, dimension;
    private static KeyMapping settingsKey, zoomKey, markersKey, quickWaypointKey;
    private static ControlKey returnTrailKey, portalRoutesKey, caveFloorsKey, floorUpKey, floorDownKey;
    private static ControlKey worldMapKey;
    private static boolean quickWaypointHeld;

    public static Identifier id(String path) { return Identifier.fromNamespaceAndPath(ID, path); }
    public static ConfigStore config() { return store; }
    public static TerrainMap terrain() { return terrain; }
    public static Navigation navigation() { return navigation; }
    public static MinimapHud hud() { return hud; }
    public static String worldScope() { return scope; }
    public static String dimension() { return dimension; }
    public static boolean zooming() { return zoomKey.isDown(); }
    public static boolean matchesWorldMapKey(KeyEvent event) { return worldMapKey.matches(event); }

    @Override public void onInitializeClient() {
        store = new ConfigStore();
        terrain = new TerrainMap(store.cachePath());
        navigation = new Navigation(store);
        hud = new MinimapHud(terrain);
        var resources = ResourceLoader.get(PackType.CLIENT_RESOURCES);
        var terrainColors = id("terrain_colors");
        resources.registerReloadListener(terrainColors, (ResourceManagerReloadListener) manager -> terrain.reloadTextures());
        resources.addListenerOrdering(ResourceReloaderKeys.Client.MODELS, terrainColors);
        var keys = KeyMapping.Category.register(id("controls"));
        settingsKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.wexsensemap.settings", InputConstants.KEY_Y, keys));
        zoomKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.wexsensemap.zoom", InputConstants.KEY_Z, keys) {
            @Override public void setDown(boolean down) {
                // Observe releases even if the binding is pressed again before the next HUD frame.
                if (!down && isDown()) hud.endZoom();
                super.setDown(down);
            }
        });
        markersKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.wexsensemap.markers", InputConstants.KEY_U, keys));
        quickWaypointKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.wexsensemap.quick_waypoint", InputConstants.KEY_EQUALS, keys));
        worldMapKey = new ControlKey("world_map", InputConstants.KEY_M, keys);
        returnTrailKey = new ControlKey("return_trail", InputConstants.KEY_K, keys);
        portalRoutesKey = new ControlKey("portal_routes", InputConstants.UNKNOWN.getValue(), keys);
        caveFloorsKey = new ControlKey("cave_floors", InputConstants.UNKNOWN.getValue(), keys);
        floorUpKey = new ControlKey("floor_up", InputConstants.UNKNOWN.getValue(), keys);
        floorDownKey = new ControlKey("floor_down", InputConstants.UNKNOWN.getValue(), keys);
        HudText.registerPipeline();
        ChunkPreviewRenderer.registerPictureInPicture();
        HudElementRegistry.attachElementBefore(VanillaHudElements.HOTBAR, id("minimap"), hud::render);
        HudElementRegistry.attachElementBefore(VanillaHudElements.CROSSHAIR, id("world_waypoints"), hud::renderWaypoints);
        ClientReceiveMessageEvents.CHAT.register((message, signed, sender, type, time) -> hud.handleRadarChat(message));
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (!overlay) hud.handleRadarChat(message);
        });
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> hud.resetRadarChat());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> hud.resetRadarChat());
        ClientTickEvents.END_CLIENT_TICK.register(WexSenseClient::tick);
        ClientChunkEvents.CHUNK_LOAD.register((world, chunk) -> dirty(world, chunk.getPos().x(), chunk.getPos().z(), false));
        ClientChunkEvents.CHUNK_UNLOAD.register((world, chunk) -> dirty(world, chunk.getPos().x(), chunk.getPos().z(), true));
        ClientLifecycleEvents.CLIENT_STARTED.register(WexSenseClient::updateNavigationBindings);
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            if (client.gui.screen() instanceof WorldMapScreen map) map.saveView();
            navigation.saveTrail();
            hud.close();
            BackdropCopy.close();
            terrain.close();
        });
    }

    private static void updateNavigationBindings(Minecraft client) {
        if (store.navigationBindingsUpdated()) return;
        boolean changed = portalRoutesKey.unbindLegacyDefault(InputConstants.KEY_N);
        changed |= caveFloorsKey.unbindLegacyDefault(InputConstants.KEY_J);
        changed |= floorUpKey.unbindLegacyDefault(InputConstants.KEY_PAGEUP);
        changed |= floorDownKey.unbindLegacyDefault(InputConstants.KEY_PAGEDOWN);
        if (changed) {
            KeyMapping.resetMapping();
            client.options.save();
        }
        store.rememberNavigationBindingsUpdated();
    }

    private static void tick(Minecraft client) {
        syncWorld(client);
        WorldMapScreen map = client.gui.screen() instanceof WorldMapScreen screen ? screen : null;
        boolean showMapTerrain = map != null && map.showsCurrentTerrain();
        if (observed != null && client.player != null) {
            LocalPlayer player = client.player;
            var preferences = store.active();
            hud.tick(client, preferences, showMapTerrain);
            terrain.tick(player.getBlockX(), player.getBlockY(), player.getBlockZ(), preferences, hud.zoomedReach(),
                    showMapTerrain, showMapTerrain ? map.terrainY() : null);
        }
        navigation.tick(client, scope, dimension, store.active(), terrain.isDepthView() && !showMapTerrain);
        // Minecraft queues OS key-repeat clicks too. Consume them without creating duplicate waypoints.
        boolean quickPressed = consumePresses(quickWaypointKey) && !quickWaypointHeld;
        quickWaypointHeld = quickWaypointKey.isDown();
        boolean markersPressed = consumePresses(markersKey);
        boolean settingsPressed = consumePresses(settingsKey);
        boolean mapPressed = worldMapKey.pressed();
        boolean trailPressed = returnTrailKey.pressed(), portalsPressed = portalRoutesKey.pressed();
        boolean floorsPressed = caveFloorsKey.pressed(), upPressed = floorUpKey.pressed(), downPressed = floorDownKey.pressed();
        if (client.gui.screen() != null || client.player == null || scope == null || dimension == null) return;
        if (quickPressed) quickWaypoint(client, client.player);
        if (trailPressed && client.player.isAlive() && !client.player.isSpectator()) navigation.toggleTrail(client);
        var settings = store.active();
        if (portalsPressed) {
            settings.portalRoutes = !settings.portalRoutes;
            showToggle(client, "portal_routes", settings.portalRoutes);
        }
        if (floorsPressed) {
            settings.caveFloors = !settings.caveFloors;
            showToggle(client, "cave_floors", settings.caveFloors);
        }
        if (portalsPressed || floorsPressed) store.saveSettings();
        if (settings.enabled && settings.terrain && settings.caveFloors && terrain.isDepthView() && upPressed != downPressed) {
            terrain.stepFloor(upPressed ? 1 : -1, client.player.getBlockY());
        }
        if (mapPressed) client.gui.setScreen(new WorldMapScreen(null));
        else if (markersPressed) client.gui.setScreen(SettingsScreen.openMarkerManagement());
        else if (settingsPressed) client.gui.setScreen(new SettingsScreen(null));
    }

    private static void showToggle(Minecraft client, String key, boolean enabled) {
        client.gui.hud.setOverlayMessage(Component.translatable("wexsensemap.hud.navigation." + (enabled ? "enabled" : "disabled"),
                Component.translatable("wexsensemap.gui.option." + key)), false);
    }

    private static final class ControlKey extends KeyMapping {
        private boolean wasDown;

        ControlKey(String name, int key, Category category) {
            super("key.wexsensemap." + name, key, category);
            KeyMappingHelper.registerKeyMapping(this);
        }

        boolean pressed() {
            boolean pressed = consumePresses(this) && !wasDown;
            wasDown = isDown();
            return pressed;
        }

        boolean unbindLegacyDefault(int keyCode) {
            if (key != InputConstants.Type.KEYBOARD.getOrCreate(keyCode)) return false;
            setKey(InputConstants.UNKNOWN);
            return true;
        }
    }

    private static boolean consumePresses(KeyMapping key) {
        boolean pressed = false;
        while (key.consumeClick()) pressed = true;
        return pressed;
    }

    private static void quickWaypoint(Minecraft client, LocalPlayer player) {
        Waypoint mark = new Waypoint();
        mark.name = newWaypointName(scope, dimension);
        mark.world = scope;
        mark.dimension = dimension;
        mark.x = player.getBlockX();
        mark.y = player.getBlockY();
        mark.z = player.getBlockZ();
        mark.color = newWaypointColor();
        store.waypoints().add(mark);
        store.saveWaypoints();
        client.gui.hud.setOverlayMessage(Component.translatable("wexsensemap.hud.waypoint_created", mark.name), false);
    }

    public static String newWaypointName(String world, String dimension) {
        BigInteger highest = BigInteger.ZERO;
        for (Waypoint existing : store.waypoints()) {
            if (world.equals(existing.world) && dimension.equals(existing.dimension)
                    && NUMERIC_WAYPOINT_NAME.matcher(existing.name).matches()) {
                highest = highest.max(new BigInteger(existing.name));
            }
        }
        return highest.add(BigInteger.ONE).toString();
    }

    public static int newWaypointColor() {
        var random = ThreadLocalRandom.current();
        return java.awt.Color.HSBtoRGB(random.nextFloat(), random.nextFloat(.5f, .8f),
                random.nextFloat(.75f, .95f)) & 0xffffff;
    }

    private static void syncWorld(Minecraft client) {
        if (observed == client.level) return;
        observed = client.level;
        String label = null;
        if (observed == null) {
            scope = null;
            dimension = null;
        } else {
            dimension = observed.dimension().identifier().toString();
            var integrated = client.getSingleplayerServer();
            var server = client.getCurrentServer();
            var connection = client.getConnection();
            if (integrated != null) {
                scope = "local:" + integrated.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
                label = integrated.getWorldData().getLevelName();
            } else if (server != null) {
                scope = "remote:" + server.ip.strip().toLowerCase(Locale.ROOT);
                label = server.name;
            } else {
                scope = "remote:" + (connection != null ? connection.getConnection().getRemoteAddress() : "unknown");
            }
        }
        if (scope != null && (label == null || label.isBlank())) label = WorldArchive.label(scope);
        terrain.reset(observed, scope, dimension, label);
        hud.reset();
    }

    public static void dirty(Level level, int x, int z, boolean unload) {
        if (terrain != null && level instanceof ClientLevel clientLevel) {
            if (clientLevel != observed && clientLevel == Minecraft.getInstance().level) syncWorld(Minecraft.getInstance());
            terrain.dirty(clientLevel, x, z, unload);
        }
    }

    public static void recordDeath(int playerId, Component reason) {
        Minecraft client = Minecraft.getInstance();
        if (store == null || client.player == null || client.player.getId() != playerId) return;
        syncWorld(client);
        if (scope == null || store.active().deathMarkersExcluded(scope)) return;
        DeathMark death = new DeathMark();
        death.world = scope;
        death.dimension = dimension;
        death.x = client.player.getBlockX();
        death.y = client.player.getBlockY();
        death.z = client.player.getBlockZ();
        death.time = System.currentTimeMillis();
        String message = reason == null ? "" : reason.getString();
        death.reason = message.isBlank() ? "wexsensemap.death.unknown" : message;
        store.addDeath(death);
    }
}
