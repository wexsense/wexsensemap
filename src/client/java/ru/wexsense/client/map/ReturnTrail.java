package ru.wexsense.client.map;

import java.util.ArrayDeque;
import java.util.List;
import net.minecraft.world.phys.Vec3;
import ru.wexsense.client.config.ConfigStore.SavedTrail;

final class ReturnTrail {
    private static final int MAX_POINTS = 4096;
    private final ArrayDeque<Vec3> recorded = new ArrayDeque<>();
    private List<Vec3> route = List.of();
    private int next = -1;

    void reset() {
        recorded.clear();
        stop();
    }

    SavedTrail snapshot(String world, String dimension) {
        return active() ? new SavedTrail(world, dimension, route, next) : null;
    }

    void restore(SavedTrail saved) {
        List<Vec3> points = saved.points();
        if (points == null || points.size() < 2 || points.size() > MAX_POINTS
                || saved.next() < 0 || saved.next() >= points.size()) return;
        for (Vec3 point : points) {
            if (point == null || !Double.isFinite(point.x) || !Double.isFinite(point.y) || !Double.isFinite(point.z)) return;
        }
        route = List.copyOf(points);
        recorded.addAll(route);
        next = saved.next();
    }

    void tick(Vec3 position) {
        if (active()) {
            while (next >= 0 && reached(position, route.get(next))) next--;
            if (active()) return;
            reset();
        }
        Vec3 last = recorded.peekLast();
        if (last != null && last.distanceToSqr(position) < 4 && Math.abs(last.y - position.y) < 1.5) return;
        if (recorded.size() == MAX_POINTS) recorded.removeFirst();
        recorded.addLast(position);
    }

    boolean start(Vec3 position) {
        if (recorded.size() < 2) return false;
        route = List.copyOf(recorded);
        next = route.size() - 1;
        while (next >= 0 && reached(position, route.get(next))) next--;
        if (active()) return true;
        stop();
        return false;
    }

    void stop() {
        next = -1;
        route = List.of();
    }

    private static boolean reached(Vec3 position, Vec3 point) {
        return Math.abs(position.y - point.y) <= 1.25 && position.distanceToSqr(point) <= 2.25;
    }

    boolean active() { return next >= 0; }
    Vec3 target() { return route.get(next); }
    List<Vec3> visiblePoints() { return active() ? route.subList(Math.max(0, next - 63), next + 1) : List.of(); }
}
