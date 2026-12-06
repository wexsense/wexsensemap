#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <wexsensemap:vendored/mre_rounding.glsl>
#include <wexsensemap:vendored/reglass_blur.glsl>

uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
layout(location = 0) in vec2 terrainUv;
layout(location = 1) in vec2 panelUv;
layout(location = 2) flat in vec4 panelParams;
layout(location = 3) in vec2 backdropUv;
layout(location = 0) out vec4 fragColor;

#include <wexsensemap:map_terrain_sampling.glsl>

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
        // World color is RGB. Its alpha is not a scene-coverage channel.
        vec3 scene = blurBackdrop(Sampler1, backdropUv, texel).rgb;
        outColor = vec4(mix(scene, tint, density), 1.0);
    }
    // Opaque block colors mixed with transparent black gaps are already premultiplied.
    // Composite over glass, then unpremultiply for Minecraft's GUI alpha blend.
    float glassAlpha = (1.0 - tile.a) * outColor.a;
    float alpha = tile.a + glassAlpha;
    vec3 rgb = (tile.rgb * panelParams.g + outColor.rgb * glassAlpha) / max(alpha, 0.00001);
    fragColor = vec4(rgb, coverage * alpha) * ColorModulator;
}
