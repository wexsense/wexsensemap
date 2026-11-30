vec4 sampleBlockEdge(vec2 position, vec2 footprint, vec2 atlasSize) {
    vec2 blend = clamp((fract(position) - 0.5) / footprint + 0.5, 0.0, 1.0);
    return textureLod(Sampler0, (floor(position) + blend + 0.5) / atlasSize, 0.0);
}

float blockWeight(float left, float right, float center) {
    return clamp(right - center + 0.5, 0.0, 1.0) - clamp(left - center + 0.5, 0.0, 1.0);
}

vec4 sampleTexelCoverage(vec2 uv) {
    vec2 atlasSize = vec2(textureSize(Sampler0, 0));
    vec2 position = uv * atlasSize - 0.5;
    vec2 footprint = max(abs(dFdx(position)) + abs(dFdy(position)), vec2(0.001));
    if (max(footprint.x, footprint.y) <= 1.0) return sampleBlockEdge(position, footprint, atlasSize);

    // Integrate the texture-space pixel footprint. Linear sampling combines each 2×2 group
    // of covered blocks in one lookup, with partial coverage only at the footprint's edges.
    vec2 left = position - footprint * 0.5, right = position + footprint * 0.5;
    ivec2 first = ivec2(floor(left + 0.5)), end = ivec2(ceil(right + 0.5));
    vec4 sum = vec4(0.0);
    for (int y = first.y; y < end.y; y += 2) {
        float y0 = blockWeight(left.y, right.y, float(y));
        float y1 = blockWeight(left.y, right.y, float(y + 1));
        float wy = y0 + y1;
        for (int x = first.x; x < end.x; x += 2) {
            float x0 = blockWeight(left.x, right.x, float(x));
            float x1 = blockWeight(left.x, right.x, float(x + 1));
            float wx = x0 + x1;
            vec2 at = vec2(float(x), float(y)) + vec2(x1 / max(wx, 0.00001), y1 / max(wy, 0.00001));
            sum += textureLod(Sampler0, (at + 0.5) / atlasSize, 0.0) * (wx * wy);
        }
    }
    return sum / (footprint.x * footprint.y);
}
