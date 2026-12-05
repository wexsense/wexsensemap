#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <wexsensemap:vendored/mre_rounding.glsl>
#ifdef CLIP_TO_MAP
#include <wexsensemap:map_caption_clip.glsl>
#endif

layout(location = 0) in vec2 texCoord0;
layout(location = 1) in vec4 vertexColor;
layout(location = 0) out vec4 fragColor;

void main() {
    vec2 halfSize = 0.5 / max(fwidth(texCoord0), vec2(0.00001));
    float radius = min(halfSize.x, halfSize.y) * 0.52;
    float distance = rdist((texCoord0 - 0.5) * 2.0 * halfSize, halfSize, vec4(radius));
    float edge = max(0.001, 0.5 * fwidth(distance));
    float coverage = 1.0 - smoothstep(-edge, edge, distance);
#ifdef CLIP_TO_MAP
    coverage *= mapClipCoverage();
#endif
    if (coverage == 0.0) discard;
    fragColor = vec4(vertexColor.rgb, vertexColor.a * coverage) * ColorModulator;
}
