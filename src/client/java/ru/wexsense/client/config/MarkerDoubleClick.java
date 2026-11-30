package ru.wexsense.client.config;

import ru.wexsense.client.config.ConfigStore.Marker;

/** Detects two quick presses on the same saved marker. */
public final class MarkerDoubleClick {
    private static final long MAX_DELAY_NS = 350_000_000L;
    private Marker target;
    private long pressedAt;

    public boolean press(Marker marker, long now) {
        if (marker == null) {
            clear();
            return false;
        }
        if (target == marker && now - pressedAt <= MAX_DELAY_NS) {
            clear();
            return true;
        }
        target = marker;
        pressedAt = now;
        return false;
    }

    public void retain(Marker marker) {
        if (target != marker) clear();
    }

    public void clear() { target = null; }
}
