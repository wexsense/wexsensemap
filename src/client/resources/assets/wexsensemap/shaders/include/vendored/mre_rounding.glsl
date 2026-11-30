// MRE2D common.glsl, v1.1-1.21.5 (extract).
// Copyright (c) 2026 sxmurxy0. MIT; see META-INF/licenses/MRE2D.txt.
float rdist(vec2 pos, vec2 size, vec4 radius) {
    radius.xy = (pos.x > 0.0) ? radius.xy : radius.wz;
    radius.x  = (pos.y > 0.0) ? radius.x : radius.y;
    vec2 v = abs(pos) - size + radius.x;
    return min(max(v.x, v.y), 0.0) + length(max(v, 0.0)) - radius.x;
}
