#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <wexsensemap:vendored/mre_rounding.glsl>

layout(location = 0) in vec2 texCoord0;
layout(location = 1) in vec4 vertexColor;
layout(location = 0) out vec4 fragColor;

void main() {
    float distance = rdist(texCoord0 - 0.5, vec2(0.5), vec4(0.23));
    float edge = max(0.0001, 0.5 * fwidth(distance));
    float coverage = 1.0 - smoothstep(-edge, edge, distance);
    fragColor = vec4(vertexColor.rgb, vertexColor.a * coverage) * ColorModulator;
}
