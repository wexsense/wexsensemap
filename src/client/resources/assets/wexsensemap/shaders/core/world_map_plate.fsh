#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <wexsensemap:vendored/reglass_rounding.glsl>

layout(location = 1) in vec2 badgeUv;
layout(location = 2) flat in vec4 tint;
layout(location = 4) flat in float stroke;
layout(location = 0) out vec4 fragColor;

void main() {
    vec2 outerHalf = 0.5 / max(fwidth(badgeUv), vec2(0.00001));
    vec2 halfSize = max(outerHalf - 1.0, vec2(0.5));
    vec2 point = (badgeUv - 0.5) * 2.0 * outerHalf;
    float radius = min(stroke, min(halfSize.x, halfSize.y));
    float dist = reglassBoxDistance(point, halfSize, radius);
    float edge = max(0.001, 0.5 * fwidth(dist));
    float coverage = 1.0 - smoothstep(-edge, edge, dist);
    if (coverage <= 0.0) discard;
    fragColor = vec4(tint.rgb, tint.a * coverage) * ColorModulator;
}
