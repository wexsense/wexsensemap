package ru.wexsense.client.map;

/** Predict one neighboring slice, retaining direction while the player is stationary. */
final class CavePrefetch {
    static final int NONE = Integer.MIN_VALUE;
    static final int RADIUS = 1;

    private int lastY = NONE;
    private int direction;

    int target(int y, int focusY, int yTolerance, int minY, int maxY) {
        if (lastY != NONE && y != lastY) direction = Integer.compare(y, lastY);
        lastY = y;
        int target = focusY + direction * (yTolerance + 1);
        return direction == 0 || target < minY || target > maxY ? NONE : target;
    }

    void reset() {
        lastY = NONE;
        direction = 0;
    }
}
