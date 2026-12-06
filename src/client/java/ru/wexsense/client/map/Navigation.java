package ru.wexsense.client.map;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import ru.wexsense.client.compat.MinecraftClientAccess;
import ru.wexsense.client.config.ConfigStore;
import ru.wexsense.client.config.ConfigStore.DeathMark;
import ru.wexsense.client.config.ConfigStore.Marker;
import ru.wexsense.client.config.ConfigStore.PortalEnd;
import ru.wexsense.client.config.ConfigStore.PortalLink;
import ru.wexsense.client.config.ConfigStore.Settings;
import ru.wexsense.client.config.ConfigStore.Waypoint;

public final class Navigation {
    public record Target(Vec3 point, Component name, int color) { }
    public record FloorPassage(Vec3 entry, int direction) { }

    private final ConfigStore store;
    private final ReturnTrail trail = new ReturnTrail();
    private final HashMap<String, ArrayList<FloorPassage>> passages = new HashMap<>();
    private Vec3 floorOrigin;
    private String world, dimension;
    private LocalPlayer previousPlayer;
    private Vec3 previousPosition;
    private PortalEnd portalContact, arrivingFrom;
    private int contactAge;
    private Target target;
    private Marker pinned;
    private PortalLink portal;
    private int portalRefresh;

    public Navigation(ConfigStore store) { this.store = store; }

    public Target target() { return target; }
    public List<Vec3> trailPoints() { return trail.visiblePoints(); }
    public List<FloorPassage> floorPassages() {
        List<FloorPassage> nearby = passages.get(dimension);
        return nearby == null ? List.of() : nearby;
    }

    public void toggleTrail(Minecraft client) {
        setTrailEnabled(client, !trail.active());
    }

    public void setTrailEnabled(Minecraft client, boolean enabled) {
        String message;
        if (enabled) {
            message = trail.active() || trail.start(client.player.position()) ? "trail_on" : "trail_empty";
        } else {
            trail.stop();
            message = "trail_off";
        }
        saveTrail();
        Settings settings = store.active();
        if (settings.worldMapTrail != enabled) {
            settings.worldMapTrail = enabled;
            store.saveSettings();
        }
        MinecraftClientAccess.showOverlay(client, text(message));
        refreshTarget(client.player.position(), settings);
    }

    public void saveTrail() {
        if (world != null) store.saveTrail(world, trail.snapshot(world, dimension));
    }

    private void resetTrail() {
        boolean wasActive = trail.active();
        trail.reset();
        if (wasActive) saveTrail();
    }

    public void tick(Minecraft client, String scope, String currentDimension, Settings settings, boolean cave) {
        LocalPlayer player = client.player;
        if (scope == null || currentDimension == null || player == null) {
            saveTrail();
            world = dimension = null;
            previousPlayer = null;
            previousPosition = null;
            portalContact = arrivingFrom = null;
            pinned = null;
            portal = null;
            target = null;
            floorOrigin = null;
            passages.clear();
            trail.reset();
            return;
        }
        Vec3 position = player.position();
        boolean sameWorld = scope.equals(world);
        boolean sameDimension = currentDimension.equals(dimension);
        if (!sameWorld) {
            passages.clear();
            saveTrail();
            trail.reset();
            var saved = store.savedTrail(scope);
            if (settings.worldMapTrail && saved != null && currentDimension.equals(saved.dimension())) trail.restore(saved);
        } else if (!sameDimension) resetTrail();
        if (!sameWorld || !sameDimension) {
            arrivingFrom = sameWorld && contactAge <= 3 ? portalContact : null;
            portalContact = null;
            portalRefresh = 0;
            previousPlayer = null;
            previousPosition = null;
            floorOrigin = null;
        }
        world = scope;
        dimension = currentDimension;
        if (!settings.worldMapTrail && trail.active()) resetTrail();
        if (MinecraftClientAccess.screen(client) instanceof LevelLoadingScreen) return;

        if (previousPosition != null && (player != previousPlayer || previousPosition.distanceToSqr(position) > 24 * 24)) {
            resetTrail();
            floorOrigin = null;
        }
        previousPlayer = player;
        previousPosition = position;
        if (arrivingFrom != null) {
            if (player.isAlive()) {
                store.rememberPortal(new PortalLink(scope, arrivingFrom, endpoint(dimension, player.blockPosition())));
            }
            arrivingFrom = null;
        }
        if (player.isAlive() && !player.isSpectator()) {
            if (portalContact != null && ++contactAge > 3) portalContact = null;
            BlockPos contact = touchingPortal(player);
            if (contact != null) {
                portalContact = endpoint(dimension, contact);
                contactAge = 0;
            }
            boolean wasRetracing = trail.active();
            trail.tick(position);
            if (wasRetracing && !trail.active()) saveTrail();
            if (cave && settings.caveFloors) observeFloorPassage(position);
            else floorOrigin = null;
        } else {
            portalContact = null;
            floorOrigin = null;
            resetTrail();
        }
        refreshTarget(position, settings);
    }

    private void observeFloorPassage(Vec3 position) {
        if (floorOrigin == null || Math.hypot(position.x - floorOrigin.x, position.z - floorOrigin.z) > 9) {
            floorOrigin = position;
            return;
        }
        double change = position.y - floorOrigin.y;
        if (Math.abs(change) < 4) return;
        int direction = change > 0 ? 1 : -1;
        var known = passages.computeIfAbsent(dimension, ignored -> new ArrayList<>());
        Vec3 entry = floorOrigin;
        floorOrigin = position;
        for (FloorPassage passage : known) {
            if (passage.direction == direction && passage.entry.distanceToSqr(entry) <= 9) return;
        }
        if (known.size() == 128) known.removeFirst();
        known.add(new FloorPassage(entry, direction));
    }

    private void refreshTarget(Vec3 position, Settings settings) {
        Marker mark = store.pinnedMarker(world);
        if (mark != pinned) {
            pinned = mark;
            portalRefresh = 0;
        }
        if (trail.active()) {
            target = new Target(trail.target(), text("trail_target"), 0xff67ddd0);
        } else if (mark == null || !mark.enabled || settings.markerOpacity == 0
                || (mark instanceof DeathMark ? !settings.showDeaths(world) : !settings.waypoints)) {
            target = null;
        } else if (dimension.equals(mark.dimension)) {
            target = mark instanceof Waypoint waypoint
                    ? new Target(position(mark.x, mark.y, mark.z), Component.literal(waypoint.name), 0xff000000 | waypoint.color)
                    : new Target(position(mark.x, mark.y, mark.z), text("death_target"), 0xffff5f68);
        } else if (settings.portalRoutes) {
            if (--portalRefresh <= 0) {
                portal = firstPortal(store.portalLinks(world), dimension, position, mark.dimension,
                        position(mark.x, mark.y, mark.z));
                portalRefresh = 20;
            }
            target = portal == null ? new Target(null, text("portal_unknown"), 0xffdbc5ff)
                    : new Target(position(portal.from()), text("portal_target"), 0xffcda9ff);
        } else {
            portalRefresh = 0;
            target = null;
        }
    }

    static PortalLink firstPortal(List<PortalLink> links, String current, Vec3 player, String destination, Vec3 goal) {
        var hops = new HashMap<String, Integer>();
        var remaining = new ArrayDeque<String>();
        hops.put(destination, 0);
        remaining.add(destination);
        while (!remaining.isEmpty()) {
            String next = remaining.removeFirst();
            for (PortalLink link : links) {
                if (link.to().dimension().equals(next) && hops.putIfAbsent(link.from().dimension(), hops.get(next) + 1) == null) {
                    remaining.addLast(link.from().dimension());
                }
            }
        }
        Integer distance = hops.get(current);
        if (distance == null) return null;
        PortalLink best = null;
        double bestCost = Double.POSITIVE_INFINITY;
        for (PortalLink link : links) {
            if (!link.from().dimension().equals(current) || !Objects.equals(hops.get(link.to().dimension()), distance - 1)) continue;
            double cost = player.distanceTo(position(link.from()));
            if (distance == 1) cost += goal.distanceTo(position(link.to()));
            if (cost < bestCost) {
                best = link;
                bestCost = cost;
            }
        }
        return best;
    }

    private static BlockPos touchingPortal(LocalPlayer player) {
        var box = player.getBoundingBox();
        var pos = new BlockPos.MutableBlockPos();
        for (int y = Mth.floor(box.minY - .1); y <= Mth.floor(box.maxY - .001); y++) {
            for (int z = Mth.floor(box.minZ); z <= Mth.floor(box.maxZ - .001); z++) {
                for (int x = Mth.floor(box.minX); x <= Mth.floor(box.maxX - .001); x++) {
                    var block = player.level().getBlockState(pos.set(x, y, z));
                    if (block.is(Blocks.NETHER_PORTAL) || block.is(Blocks.END_PORTAL)) return pos.immutable();
                }
            }
        }
        return null;
    }

    private static PortalEnd endpoint(String dimension, BlockPos pos) {
        return new PortalEnd(dimension, pos.getX(), pos.getY(), pos.getZ());
    }

    private static Vec3 position(PortalEnd portal) { return position(portal.x(), portal.y(), portal.z()); }
    private static Vec3 position(int x, int y, int z) { return new Vec3(x + .5, y, z + .5); }
    private static Component text(String key) { return Component.translatable("wexsensemap.hud.navigation." + key); }
}
