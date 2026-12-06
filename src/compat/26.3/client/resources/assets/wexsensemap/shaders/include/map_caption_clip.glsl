layout(location = 6) in vec2 mapOffset;
layout(location = 7) flat in vec2 mapShape;

float mapClipCoverage() {
    float distance = rdist(mapOffset, vec2(mapShape.x), vec4(mapShape.y));
    // Match the terrain panel: the last physical pixel fades inward, not beyond the rim.
    return 1.0 - smoothstep(-1.0, 0.0, distance);
}
