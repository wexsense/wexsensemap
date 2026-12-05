#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;

layout(location = 0) in vec2 texCoord0;
layout(location = 1) in vec4 vertexColor;

layout(location = 0) out vec4 fragColor;

void main() {
    vec4 glyph = texture(Sampler0, texCoord0);
#ifdef INTENSITY_TEXTURE
    glyph = vec4(1.0, 1.0, 1.0, glyph.r);
#endif
    // Preserve the contrast of narrow strokes when filtering the bitmap at small HUD sizes.
    float coverage = min(glyph.a * 1.6, 1.0);
    fragColor = vec4(glyph.rgb, coverage) * vertexColor * ColorModulator;
}
