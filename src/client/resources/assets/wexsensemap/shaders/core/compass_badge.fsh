#version 330

#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <wexsensemap:vendored/mre_rounding.glsl>

in vec2 texCoord0;
in vec4 vertexColor;
out vec4 fragColor;

void main() {
    float distance = rdist(texCoord0 - 0.5, vec2(0.5), vec4(0.23));
    float edge = max(0.0001, 0.5 * fwidth(distance));
    float coverage = 1.0 - smoothstep(-edge, edge, distance);
    fragColor = vec4(vertexColor.rgb, vertexColor.a * coverage) * ColorModulator;
}
