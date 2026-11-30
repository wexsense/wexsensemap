#version 330

#moj_import <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;
in vec2 texCoord0;
in vec4 vertexColor;
out vec4 fragColor;

#moj_import <wexsensemap:map_terrain_sampling.glsl>

void main() {
    vec4 terrain = sampleTexelCoverage(texCoord0);
    if (terrain.a <= 0.0) discard;
    fragColor = vec4(terrain.rgb / terrain.a, terrain.a) * vertexColor * ColorModulator;
}
