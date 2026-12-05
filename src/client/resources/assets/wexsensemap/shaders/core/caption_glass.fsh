#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <wexsensemap:vendored/mre_rounding.glsl>
#include <wexsensemap:map_caption_clip.glsl>
#include <wexsensemap:vendored/reglass_blur.glsl>
#include <wexsensemap:hud_caption_glass.glsl>

uniform sampler2D Sampler0;
layout(location = 2) in vec2 terrainUv;
layout(location = 3) in vec2 panelUv;
layout(location = 4) flat in vec4 panelParams;
layout(location = 0) out vec4 fragColor;

void main() {
    // The quad extends one physical pixel beyond the nominal badge on each side.
    vec2 outerHalf = 0.5 / max(fwidth(panelUv), vec2(0.00001));
    vec2 halfSize = outerHalf - 1.0;
    float radius = min(halfSize.x, halfSize.y) * 0.52;
    float dist = rdist((panelUv - 0.5) * 2.0 * outerHalf, halfSize, vec4(radius));
    float edge = max(0.001, 0.5 * fwidth(dist));
    float coverage = (1.0 - smoothstep(-edge, edge, dist)) * mapClipCoverage();
    vec2 dx = dFdx(terrainUv), dy = dFdy(terrainUv);
    if (coverage == 0.0) discard;

    vec3 tint = vec3(panelParams.g);
    vec4 scene = blurBackdrop(Sampler0, terrainUv, vec2(length(dx), length(dy)));
    scene.rgb *= panelParams.r;
    vec4 glass = hudCaptionGlass(vec4(tint, panelParams.a), dist, panelUv.y, scene);
    fragColor = vec4(glass.rgb, glass.a * coverage) * ColorModulator;
}
