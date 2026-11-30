// ReGlass liquid_glass_gui.fsh at 352a67f8ccfbfaa709f60cc354d26ca4a5f3af78.
// Copyright (c) 2025 ReStudio By RedxAx. MIT; see META-INF/licenses/ReGlass.txt.
// Distance-only, uniform-radius form of sdgBox; the HUD does not need normals.
float reglassBoxDistance(vec2 p, vec2 halfSize, float radius) {
    vec2 w = abs(p) - (halfSize - radius);
    float g = max(w.x, w.y);
    return (g > 0.0 ? length(max(w, 0.0)) : g) - radius;
}
