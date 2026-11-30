#version 330

#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <wexsensemap:vendored/mre_rounding.glsl>
#moj_import <wexsensemap:vendored/reglass_blur.glsl>

uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
in vec2 terrainUv;
in vec2 panelUv;
flat in vec4 panelParams;
out vec4 fragColor;

#moj_import <wexsensemap:map_terrain_sampling.glsl>

void main() {
    bool blurred = panelParams.b > 0.0;
    vec4 tile = sampleTexelCoverage(terrainUv);
    float px = max(max(abs(dFdx(panelUv.x)), abs(dFdy(panelUv.y))), 0.0001);
    float radius = panelParams.r * 0.5;
    float dist = rdist(panelUv - 0.5, vec2(0.5), vec4(radius));
    float coverage = radius == 0.0 ? 1.0 : 1.0 - smoothstep(-px, 0.0, dist);
    if (coverage == 0.0) discard;

    if (tile.a >= 0.9999) {
        fragColor = vec4(tile.rgb * panelParams.g, coverage) * ColorModulator;
        return;
    }

    float density = panelParams.a;
    vec3 tint = vec3(10.0 / 255.0);
    float rim = (1.0 - smoothstep(px, px * 3.0, abs(dist))) * (1.0 - 0.68 * panelUv.y);
    tint = mix(tint, vec3(1.0), rim * 0.085);
    vec4 outColor = vec4(tint, density);
    if (blurred) {
        vec2 texel = 1.0 / vec2(textureSize(Sampler1, 0));
        vec2 pad = 8.0 * texel;
        vec2 screenUv = mix(pad, 1.0 - pad, vec2(panelUv.x, 1.0 - panelUv.y));
        // World color is RGB. Its alpha is not a scene-coverage channel.
        vec3 scene = blurBackdrop(Sampler1, screenUv, texel).rgb;
        outColor = vec4(mix(scene, tint, density), 1.0);
    }
    // Opaque block colors mixed with transparent black gaps are already premultiplied.
    // Composite over glass, then unpremultiply for Minecraft's GUI alpha blend.
    float glassAlpha = (1.0 - tile.a) * outColor.a;
    float alpha = tile.a + glassAlpha;
    vec3 rgb = (tile.rgb * panelParams.g + outColor.rgb * glassAlpha) / max(alpha, 0.00001);
    fragColor = vec4(rgb, coverage * alpha) * ColorModulator;
}
