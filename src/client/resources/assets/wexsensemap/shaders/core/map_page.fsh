#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;
layout(location = 0) in vec2 texCoord0;
layout(location = 1) in vec4 vertexColor;
layout(location = 0) out vec4 fragColor;

#include <wexsensemap:map_terrain_sampling.glsl>

void main() {
    vec4 terrain = sampleTexelCoverage(texCoord0);
    if (terrain.a <= 0.0) discard;
    fragColor = vec4(terrain.rgb / terrain.a, terrain.a) * vertexColor * ColorModulator;
}
