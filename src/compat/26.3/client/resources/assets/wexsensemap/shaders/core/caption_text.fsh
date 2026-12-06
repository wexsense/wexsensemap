#version 330
#extension GL_ARB_separate_shader_objects : require

// Combined radar caption: the rounded nameplate badge and its MSDF text are one GUI element,
// so every nameplate renders as a single batchable draw. Normal.z selects the quad material.

#include <minecraft:dynamictransforms.glsl>
#include <wexsensemap:vendored/mre_rounding.glsl>
#include <wexsensemap:map_caption_clip.glsl>
#include <wexsensemap:vendored/reglass_blur.glsl>
#include <wexsensemap:hud_caption_glass.glsl>

uniform sampler2D Sampler0;
#ifdef TERRAIN_GLASS
uniform sampler2D Sampler1;
#define MSDF_TEXTURE Sampler1
#else
#define MSDF_TEXTURE Sampler0
#endif

layout(location = 2) in vec2 terrainUv;
layout(location = 1) in vec4 vertexColor;
layout(location = 4) flat in vec4 panelParams;
layout(location = 3) in vec2 panelUv;
layout(location = 5) in float panelKind;
layout(location = 0) out vec4 fragColor;

// Matches the -pxrange argument used for the Inter atlases.
const float DISTANCE_RANGE = 4.0;

float median(float r, float g, float b) {
    return max(min(r, g), min(max(r, g), b));
}

float glyphCoverage(vec2 uv, float pixelRange) {
    vec3 msdfSample = texture(MSDF_TEXTURE, uv).rgb;
    return clamp((median(msdfSample.r, msdfSample.g, msdfSample.b) - 0.5) * pixelRange + 0.5, 0.0, 1.0);
}

void main() {
    // Resolve screen-space derivatives before the per-quad branch; both materials need them.
    vec2 uvDx = dFdx(terrainUv), uvDy = dFdy(terrainUv);
    vec2 uvPerPixel = max(abs(uvDx) + abs(uvDy), vec2(0.000001));
    vec2 panelPerPixel = max(abs(dFdx(panelUv)) + abs(dFdy(panelUv)), vec2(0.000001));
    if (panelKind > 0.5) {
        // Rounded nameplate badge. The quad extends one physical pixel beyond the nominal badge.
        vec2 outerHalf = 0.5 / panelPerPixel;
#ifdef TERRAIN_GLASS
        vec2 halfSize = outerHalf - 1.0;
#else
        vec2 halfSize = outerHalf;
#endif
        float radius = min(halfSize.x, halfSize.y) * 0.52;
        float dist = rdist((panelUv - 0.5) * 2.0 * outerHalf, halfSize, vec4(radius));
        float edge = max(0.001, 0.5 * fwidth(dist));
        float coverage = (1.0 - smoothstep(-edge, edge, dist)) * mapClipCoverage();
        if (coverage == 0.0) discard;
#ifdef TERRAIN_GLASS
        vec4 scene = blurBackdrop(Sampler0, terrainUv, vec2(length(uvDx), length(uvDy)));
        scene.rgb *= panelParams.r;
        vec4 glass = hudCaptionGlass(vec4(vec3(panelParams.g), panelParams.a), dist, panelUv.y, scene);
        fragColor = vec4(glass.rgb, glass.a * coverage) * ColorModulator;
#else
        fragColor = vec4(vertexColor.rgb, vertexColor.a * coverage) * ColorModulator;
#endif
    } else {
        // MSDF text glyph. panelUv carries the 0..1 corner flags, as in the plain text shader.
        vec2 unitRange = vec2(DISTANCE_RANGE) / vec2(textureSize(MSDF_TEXTURE, 0));
        float screenPxRange = 0.5 * dot(unitRange, 1.0 / uvPerPixel);
        vec2 atlasSpan = uvPerPixel / panelPerPixel;
        vec2 low = terrainUv - panelUv * atlasSpan;
        vec2 high = low + atlasSpan;
        vec2 x = 0.25 * uvDx, y = 0.25 * uvDy;
        float alpha;
        if (screenPxRange < 2.0) {
            // Sample four subpixels. Clamp the taps to this glyph to keep adjacent atlas tiles out.
            float tapRange = max(2.0 * screenPxRange, 1.0);
            alpha = 0.25 * (glyphCoverage(clamp(terrainUv - x - y, low, high), tapRange)
                    + glyphCoverage(clamp(terrainUv + x - y, low, high), tapRange)
                    + glyphCoverage(clamp(terrainUv - x + y, low, high), tapRange)
                    + glyphCoverage(clamp(terrainUv + x + y, low, high), tapRange));
        } else {
            alpha = glyphCoverage(terrainUv, screenPxRange);
        }
        alpha *= mapClipCoverage();
        if (alpha <= 0.002) {
            discard;
        }
        fragColor = vec4(vertexColor.rgb, vertexColor.a * alpha) * ColorModulator;
    }
}
