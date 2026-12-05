layout(location = 2) flat in ivec4 texelBounds;

vec4 fetchIconTexel(sampler2D atlas, ivec2 texel) {
    texel = clamp(texel, texelBounds.xy, texelBounds.zw);
    vec4 color = texelFetch(atlas, texel, 0);
#ifndef RADAR_PREMULTIPLIED
    // Blend RGB in premultiplied form so hidden colors in transparent pixels cannot create halos.
    color.rgb *= color.a;
#endif
#ifdef RADAR_SKIN_OVERLAY
    // In a skin layout the second face starts 32/64 of the texture width to the right.
    vec4 hat = texelFetch(atlas, texel + ivec2(textureSize(atlas, 0).x / 2, 0), 0);
    hat.rgb *= hat.a;
    // Compose before averaging: blending two filtered quads darkens their shared edge
    // and makes the overlay change contrast as it moves over a pixel boundary.
    color = hat + color * (1.0 - hat.a);
#endif
    return color;
}

vec4 averagePortraitTexels(sampler2D atlas, vec2 start, vec2 end) {
    ivec2 first = ivec2(floor(start));
    ivec2 last = ivec2(ceil(end)) - 1;
    vec4 sum = vec4(0.0);
    for (int y = first.y; y <= last.y; ++y) {
        float wy = min(end.y, float(y + 1)) - max(start.y, float(y));
        for (int x = first.x; x <= last.x; ++x) {
            float wx = min(end.x, float(x + 1)) - max(start.x, float(x));
            sum += fetchIconTexel(atlas, ivec2(x, y)) * (wx * wy);
        }
    }
    vec4 color = sum / ((end.x - start.x) * (end.y - start.y));
#ifndef RADAR_PREMULTIPLIED
    if (color.a > 0.0) color.rgb /= color.a;
#endif
    return color;
}

vec4 sampleRectPortrait(sampler2D atlas, vec2 texel, vec2 footprint, out float coverage) {
    vec2 lower = vec2(texelBounds.xy);
    vec2 upper = vec2(texelBounds.zw) + 1.0;
    vec2 start = max(texel - 0.5 * footprint, lower);
    vec2 end = min(texel + 0.5 * footprint, upper);
    vec2 extent = end - start;
    vec2 area = clamp(extent / footprint, 0.0, 1.0);
    coverage = area.x * area.y;
    if (coverage <= 0.0) return vec4(0.0);

    // Integrate silhouette and detail over the same framebuffer pixel. Keep sampling
    // bounded for dense resource packs without truncating silhouette coverage.
    vec2 halfTrim = 0.5 * max(extent - 8.0, vec2(0.0));
    return averagePortraitTexels(atlas, start + halfTrim, end - halfTrim);
}
