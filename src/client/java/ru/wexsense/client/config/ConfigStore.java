package ru.wexsense.client.config;

import com.google.common.net.HostAndPort;
import com.google.common.net.InetAddresses;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.logging.LogUtils;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.Reader;
import java.net.IDN;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

public final class ConfigStore {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private static final int MAX_DEATHS = 500;
    private static final int MAX_PORTAL_LINKS = 512;

    public enum Corner { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }
    public enum PlayerMarker { CROSS, ARROW, DIAMOND, OFF }
    public enum RadarCategory {
        PLAYERS, PEACEFUL, HOSTILE, ITEMS, OTHER;

        public boolean hasPortraitRounding() {
            return this == PLAYERS || this == PEACEFUL || this == HOSTILE;
        }
    }

    public static final class RadarStyle {
        public static final int MIN_SCALE = 50, MAX_SCALE = 200;
        public boolean icons = true, names;
        public int scale = 100, nameScale = 100, rounding;

        private RadarStyle(boolean names) { this.names = names; }
        private RadarStyle() { this(false); }
        public boolean visible() { return icons || names; }

        private static RadarStyle normalize(RadarStyle style, boolean names, Boolean oldEnabled) {
            if (style == null) style = new RadarStyle(names);
            if (Boolean.FALSE.equals(oldEnabled)) style.icons = style.names = false;
            style.scale = clamp(style.scale, MIN_SCALE, MAX_SCALE);
            style.nameScale = clamp(style.nameScale, MIN_SCALE, MAX_SCALE);
            style.rounding = clamp(style.rounding, 0, 100);
            return style;
        }
    }

    public static final class Settings {
        public static final int MIN_SIZE = 96, DEFAULT_SIZE = 299, MAX_SIZE = 512;
        public static final int MIN_MAP_SPAN = 80, DEFAULT_MAP_SPAN = 128, MAX_MAP_SPAN = 176;
        public static final int MIN_PREVIEW_GRID = 1, DEFAULT_PREVIEW_GRID = 3, MAX_PREVIEW_GRID = 7;
        public int mapSpan = DEFAULT_MAP_SPAN;
        public int worldMapPreviewGrid = DEFAULT_PREVIEW_GRID;
        public Corner corner = Corner.TOP_LEFT;
        public PlayerMarker playerMarker = PlayerMarker.CROSS;
        public int playerMarkerColor = 0xf5f5f5;
        public boolean smartWheel = true;
        private List<String> deathExclusions = new ArrayList<>();
        // Size and offsets are framebuffer pixels.
        public double size = DEFAULT_SIZE;
        public int offsetX = 0, offsetY = 0, rounding = 32, glass = 84;
        public boolean centerX, centerY;
        public boolean enabled = true, terrain = true, nightShade = true, blur = true, diskCache = true;
        public boolean diskCache3d;
        public boolean cavePrefetch, incrementalAtlas, caveFloors, portalRoutes;
        public boolean worldMapWaypoints = true, worldMapDeaths = true, worldMapPlayer = true;
        public boolean worldMapTrail;
        public boolean worldMapChunkGrid;
        private Map<String, MapView> mapViews = new HashMap<>();
        public boolean radar = true;
        public int captionOpacity = 50;
        public int markerOpacity = 85, markerDistanceOpacity = 79;
        public boolean compass = true, coordinates = true, waypoints = true, deaths = true, rotateWithPlayer = true;
        private RadarStyle playerRadar = new RadarStyle(true), peacefulRadar = new RadarStyle(true),
                hostileRadar = new RadarStyle(true), itemRadar = new RadarStyle(false), otherRadar = new RadarStyle(false);
        // Read old profile fields once. Gson omits these null fields when saving the new format.
        private Integer radius;
        private Boolean players, items, mobs, other;

        public RadarStyle radarStyle(RadarCategory category) {
            return switch (category) {
                case PLAYERS -> playerRadar;
                case PEACEFUL -> peacefulRadar;
                case HOSTILE -> hostileRadar;
                case ITEMS -> itemRadar;
                case OTHER -> otherRadar;
            };
        }

        public List<String> deathExclusions() { return List.copyOf(deathExclusions); }

        public boolean addDeathExclusion(String address) {
            String normalized = normalizeServerAddress(address);
            if (normalized == null || deathExclusions.contains(normalized)) return false;
            return deathExclusions.add(normalized);
        }

        public boolean removeDeathExclusion(String address) { return deathExclusions.remove(address); }

        public boolean deathMarkersExcluded(String scope) {
            if (deathExclusions.isEmpty() || scope == null || !scope.startsWith("remote:")) return false;
            String address = scope.substring("remote:".length());
            // Socket addresses used as a fallback can look like host/IP:port or /IP:port.
            int slash = address.lastIndexOf('/');
            String socket = normalizeServerAddress(address.substring(slash + 1));
            if (socket == null) return false;
            var endpoint = HostAndPort.fromString(socket);
            if (excludes(endpoint, endpoint.getHost())) return true;
            String host = slash > 0 ? normalizeServerAddress(address.substring(0, slash)) : null;
            return host != null && excludes(endpoint, HostAndPort.fromString(host).getHost());
        }

        private boolean excludes(HostAndPort endpoint, String host) {
            String formatted = HostAndPort.fromHost(host).toString();
            return deathExclusions.contains(formatted)
                    || deathExclusions.contains(HostAndPort.fromParts(host, endpoint.getPortOrDefault(25565)).toString());
        }

        public boolean showDeaths(String scope) { return deaths && !deathMarkersExcluded(scope); }

        public MapView mapView(String map) { return mapViews.get(map); }

        public boolean rememberMapView(String map, MapView view) {
            return !view.equals(mapViews.put(map, view));
        }

        void normalize() {
            if (mapViews == null) mapViews = new HashMap<>();
            mapViews.values().removeIf(view -> view == null || !view.valid());
            if (corner == null) corner = Corner.TOP_LEFT;
            if (playerMarker == null) playerMarker = PlayerMarker.CROSS;
            playerMarkerColor &= 0xffffff;
            List<String> savedExclusions = deathExclusions;
            deathExclusions = new ArrayList<>();
            if (savedExclusions != null) savedExclusions.forEach(this::addDeathExclusion);
            size = Double.isFinite(size) ? Math.clamp(size, MIN_SIZE, MAX_SIZE) : DEFAULT_SIZE;
            mapSpan = clamp(mapSpan, MIN_MAP_SPAN, MAX_MAP_SPAN);
            worldMapPreviewGrid = clamp(worldMapPreviewGrid, MIN_PREVIEW_GRID, MAX_PREVIEW_GRID);
            offsetX = Math.max(0, offsetX);
            offsetY = Math.max(0, offsetY);
            if (radius != null) rounding = (int) Math.round(200.0 * clamp(radius, 0, 96) / size);
            rounding = clamp(rounding, 0, 100);
            glass = clamp(glass, 0, 100);
            captionOpacity = clamp(captionOpacity, 0, 100);
            markerOpacity = clamp(markerOpacity, 0, 100);
            markerDistanceOpacity = clamp(markerDistanceOpacity, 0, 100);
            playerRadar = RadarStyle.normalize(playerRadar, true, players);
            peacefulRadar = RadarStyle.normalize(peacefulRadar, true, mobs);
            hostileRadar = RadarStyle.normalize(hostileRadar, true, mobs);
            itemRadar = RadarStyle.normalize(itemRadar, false, items);
            otherRadar = RadarStyle.normalize(otherRadar, false, other);
            radius = null;
            players = items = mobs = other = null;
        }
    }

    public record MapView(double x, double z, double zoom, Integer caveY) {
        private boolean valid() { return Double.isFinite(x) && Double.isFinite(z) && Double.isFinite(zoom) && zoom > 0; }
    }

    public static final class Profile {
        public String name = "Default";
        public Settings settings = new Settings();
    }

    private static final class Profiles {
        List<Profile> profiles = new ArrayList<>();
        int selected;
        boolean navigationBindingsUpdated;
    }

    public abstract static class Marker {
        public String dimension, world;
        public int x, y, z;
        public boolean enabled = true;
        public boolean pinned;
        private long pinnedAt;
    }

    public static final class Waypoint extends Marker {
        public String name = "";
        public int color = 0x6de2f1;

        public Waypoint() {
            dimension = "minecraft:overworld";
            world = "";
        }
    }

    public static final class DeathMark extends Marker {
        public String reason;
        public long time;
    }

    public record PortalEnd(String dimension, int x, int y, int z) {
        boolean near(PortalEnd other) {
            return dimension.equals(other.dimension) && Math.abs((long) x - other.x) <= 3
                    && Math.abs((long) y - other.y) <= 4 && Math.abs((long) z - other.z) <= 3;
        }
    }

    public record PortalLink(String world, PortalEnd from, PortalEnd to) {
        boolean valid() {
            return world != null && from != null && to != null && from.dimension != null && to.dimension != null
                    && !from.dimension.equals(to.dimension);
        }
    }

    public record SavedTrail(String world, String dimension, List<Vec3> points, int next) { }

    private final Path root;
    private final Profiles profiles;
    private final List<Waypoint> waypoints;
    private final List<DeathMark> deaths;
    private final List<PortalLink> portals = new ArrayList<>();
    private final Map<String, SavedTrail> trails = new HashMap<>();

    public ConfigStore() {
        this(FabricLoader.getInstance().getConfigDir().resolve("wexsense"));
    }

    public ConfigStore(Path root) {
        this.root = root;
        profiles = load("settings.json", Profiles.class, Profiles::new);
        if (profiles.profiles == null) profiles.profiles = new ArrayList<>();
        profiles.profiles.removeIf(Objects::isNull);
        if (profiles.profiles.isEmpty()) profiles.profiles.add(new Profile());
        profiles.selected = clamp(profiles.selected, 0, profiles.profiles.size() - 1);
        for (int i = 0; i < profiles.profiles.size(); i++) {
            Profile p = profiles.profiles.get(i);
            if (p.name == null || p.name.isBlank()) p.name = "Profile " + (i + 1);
            if (p.settings == null) p.settings = new Settings();
            p.settings.normalize();
        }
        waypoints = new ArrayList<>();
        for (Waypoint waypoint : load("waypoints.json", Waypoint[].class, () -> new Waypoint[0])) {
            if (waypoint != null && waypoint.name != null && waypoint.dimension != null && waypoint.world != null) {
                waypoint.color &= 0xffffff;
                waypoints.add(waypoint);
            }
        }
        deaths = new ArrayList<>();
        for (DeathMark death : load("deathlog.json", DeathMark[].class, () -> new DeathMark[0])) {
            if (death != null && death.dimension != null && death.world != null && death.reason != null) {
                deaths.add(death);
            }
        }
        for (PortalLink link : load("portals.json", PortalLink[].class, () -> new PortalLink[0])) {
            if (link != null && link.valid()) portals.add(link);
        }
        if (portals.size() > MAX_PORTAL_LINKS) portals.subList(0, portals.size() - MAX_PORTAL_LINKS).clear();
        for (SavedTrail trail : load("return-trails.json", SavedTrail[].class, () -> new SavedTrail[0])) {
            if (trail != null && trail.world != null && trail.dimension != null) trails.put(trail.world, trail);
        }
        // A stopped client may have saved the new pin before clearing the previous file.
        var activePins = new HashMap<String, Marker>();
        boolean pinsChanged = reconcilePins(waypoints, activePins);
        pinsChanged |= reconcilePins(deaths, activePins);
        limitDeaths();
        if (!Files.exists(root.resolve("settings.json"))) saveSettings();
        if (pinsChanged || !Files.exists(root.resolve("waypoints.json"))) saveWaypoints();
        if (pinsChanged || !Files.exists(root.resolve("deathlog.json"))) saveDeaths();
    }

    public Path cachePath() { return root.resolve("cache"); }
    public Settings active() { return profiles.profiles.get(profiles.selected).settings; }
    public List<Profile> profiles() { return List.copyOf(profiles.profiles); }
    public int activeIndex() { return profiles.selected; }
    public List<Waypoint> waypoints() { return waypoints; }
    public List<DeathMark> deaths() { return deaths; }

    public void cycle(int direction) {
        profiles.selected = Math.floorMod(profiles.selected + direction, profiles.profiles.size());
        saveSettings();
    }

    public boolean createProfile(String name) {
        name = cleanName(name);
        if (name.isEmpty() || nameUsed(name, -1) || profiles.profiles.size() >= 64) return false;
        Profile profile = new Profile();
        profile.name = name;
        profile.settings = JSON.fromJson(JSON.toJsonTree(active()), Settings.class);
        profiles.profiles.add(profile);
        profiles.selected = profiles.profiles.size() - 1;
        saveSettings();
        return true;
    }

    public boolean renameProfile(String name) {
        name = cleanName(name);
        if (name.isEmpty() || nameUsed(name, activeIndex())) return false;
        profiles.profiles.get(activeIndex()).name = name;
        saveSettings();
        return true;
    }

    public boolean deleteProfile() {
        if (profiles.profiles.size() < 2) return false;
        profiles.profiles.remove(activeIndex());
        profiles.selected = Math.min(profiles.selected, profiles.profiles.size() - 1);
        saveSettings();
        return true;
    }

    public void clearWaypoints() {
        if (waypoints.isEmpty()) return;
        waypoints.clear();
        saveWaypoints();
    }

    public void addDeath(DeathMark mark) {
        deaths.add(mark);
        limitDeaths();
        saveDeaths();
    }

    public Marker pinnedMarker(String world) {
        if (world == null) return null;
        for (Waypoint mark : waypoints) if (mark.pinned && world.equals(mark.world)) return mark;
        for (DeathMark mark : deaths) if (mark.pinned && world.equals(mark.world)) return mark;
        return null;
    }

    public void saveMarker(Marker mark, boolean enabled, boolean pinned) {
        boolean waypoint = mark instanceof Waypoint;
        if (waypoint ? !waypoints.contains(mark) : !deaths.contains(mark)) return;
        if (pinned && !mark.pinned) {
            Marker previous = pinnedMarker(mark.world);
            long now = System.currentTimeMillis();
            mark.pinnedAt = previous == null || previous.pinnedAt == Long.MAX_VALUE ? now : Math.max(now, previous.pinnedAt + 1);
        }
        boolean waypointsChanged = pinned && unpinOthers(waypoints, mark);
        boolean deathsChanged = pinned && unpinOthers(deaths, mark);
        mark.enabled = enabled;
        mark.pinned = pinned;
        if (waypoint) {
            saveWaypoints();
            if (deathsChanged) saveDeaths();
        } else {
            saveDeaths();
            if (waypointsChanged) saveWaypoints();
        }
    }

    private static boolean reconcilePins(List<? extends Marker> marks, HashMap<String, Marker> activePins) {
        boolean changed = false;
        for (Marker mark : marks) {
            if (!mark.pinned) continue;
            Marker previous = activePins.get(mark.world);
            if (previous == null || mark.pinnedAt > previous.pinnedAt) {
                if (previous != null) previous.pinned = false;
                activePins.put(mark.world, mark);
            } else {
                mark.pinned = false;
            }
            changed |= previous != null;
        }
        return changed;
    }

    private static boolean unpinOthers(List<? extends Marker> marks, Marker selected) {
        boolean changed = false;
        for (Marker mark : marks) {
            if (mark != selected && mark.pinned && selected.world.equals(mark.world)) {
                mark.pinned = false;
                changed = true;
            }
        }
        return changed;
    }

    public List<PortalLink> portalLinks(String world) {
        return portals.stream().filter(link -> link.world.equals(world)).toList();
    }

    public void rememberPortal(PortalLink link) {
        if (!link.valid()) return;
        for (PortalLink existing : portals) {
            if (link.world.equals(existing.world) && link.from.near(existing.from) && link.to.near(existing.to)) return;
        }
        portals.removeIf(existing -> link.world.equals(existing.world) && link.from.near(existing.from));
        portals.add(link);
        if (portals.size() > MAX_PORTAL_LINKS) portals.removeFirst();
        save("portals.json", portals);
    }

    public SavedTrail savedTrail(String world) { return trails.get(world); }

    public void saveTrail(String world, SavedTrail trail) {
        SavedTrail previous = trail == null ? trails.remove(world) : trails.put(world, trail);
        if (!Objects.equals(previous, trail)) save("return-trails.json", trails.values());
    }

    public boolean removeDeath(DeathMark mark) {
        if (!deaths.remove(mark)) return false;
        saveDeaths();
        return true;
    }

    public boolean removeMarker(Marker mark) {
        if (mark instanceof DeathMark death) return removeDeath(death);
        if (!waypoints.remove(mark)) return false;
        saveWaypoints();
        return true;
    }

    public void clearDeaths(String scope) {
        if (scope == null) return;
        deaths.removeIf(mark -> scope.equals(mark.world));
        saveDeaths();
    }

    /** Restores only the selected profile's settings; names and world data are left alone. */
    public void resetActiveSettings() {
        profiles.profiles.get(activeIndex()).settings = new Settings();
        saveSettings();
    }

    public void saveSettings() {
        active().normalize();
        save("settings.json", profiles);
    }

    public boolean navigationBindingsUpdated() { return profiles.navigationBindingsUpdated; }

    public void rememberNavigationBindingsUpdated() {
        profiles.navigationBindingsUpdated = true;
        saveSettings();
    }

    public void saveWaypoints() { save("waypoints.json", waypoints); }
    private void saveDeaths() { save("deathlog.json", deaths); }
    private void limitDeaths() {
        int excess = deaths.size() - MAX_DEATHS;
        if (excess <= 0) return;
        for (var iterator = deaths.iterator(); excess > 0 && iterator.hasNext();) {
            if (!iterator.next().pinned) {
                iterator.remove();
                excess--;
            }
        }
        if (excess > 0) deaths.subList(0, excess).clear();
    }

    private boolean nameUsed(String name, int except) {
        String folded = name.toLowerCase(Locale.ROOT);
        for (int i = 0; i < profiles.profiles.size(); i++) {
            if (i != except && folded.equals(profiles.profiles.get(i).name.toLowerCase(Locale.ROOT))) return true;
        }
        return false;
    }

    private <T> T load(String file, Class<T> type, Supplier<T> defaults) {
        Path path = root.resolve(file);
        if (!Files.exists(path)) return defaults.get();
        try (Reader reader = Files.newBufferedReader(path)) {
            return Objects.requireNonNull(JSON.fromJson(reader, type));
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("WexSense could not read {}; using defaults", path, e);
            try {
                Files.move(path, path.resolveSibling(file + ".broken-" + System.currentTimeMillis()));
            } catch (IOException backupError) {
                LOGGER.warn("WexSense could not preserve the invalid file {}", path, backupError);
            }
            return defaults.get();
        }
    }

    private void save(String file, Object value) {
        Path temp = null;
        try {
            Files.createDirectories(root);
            temp = Files.createTempFile(root, file, ".tmp");
            Files.writeString(temp, JSON.toJson(value) + "\n", StandardCharsets.UTF_8);
            replace(temp, root.resolve(file));
        } catch (IOException e) {
            LOGGER.warn("WexSense could not save {}", file, e);
        } finally {
            if (temp != null) {
                try { Files.deleteIfExists(temp); } catch (IOException ignored) { }
            }
        }
    }

    public static void replace(Path source, Path destination) throws IOException {
        try {
            Files.move(source, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source, destination, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String normalizeServerAddress(String address) {
        if (address == null || address.isBlank()) return null;
        try {
            String input = address.strip();
            if (input.endsWith(":") && !InetAddresses.isInetAddress(input)) return null;
            var endpoint = HostAndPort.fromString(input);
            String host = endpoint.getHost();
            if (host.indexOf(':') >= 0) {
                host = InetAddresses.toAddrString(InetAddresses.forString(host));
            } else {
                host = IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES).toLowerCase(Locale.ROOT);
                if (host.endsWith(".")) host = host.substring(0, host.length() - 1);
            }
            if (host.isEmpty() || (endpoint.hasPort() && endpoint.getPort() == 0)) return null;
            return (endpoint.hasPort() ? HostAndPort.fromParts(host, endpoint.getPort()) : HostAndPort.fromHost(host)).toString();
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static String cleanName(String name) {
        if (name == null) return "";
        String trimmed = name.strip();
        return trimmed.substring(0, trimmed.offsetByCodePoints(0, Math.min(40, trimmed.codePointCount(0, trimmed.length()))));
    }

    private static int clamp(int value, int min, int max) { return Math.max(min, Math.min(max, value)); }
}
