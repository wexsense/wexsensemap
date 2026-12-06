#version 330

#moj_import <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;

in vec2 texCoord0;
in vec4 vertexColor;

out vec4 fragColor;

void main() {
    vec4 glyph = texture(Sampler0, texCoord0);
#ifdef INTENSITY_TEXTURE
    glyph = vec4(1.0, 1.0, 1.0, glyph.r);
#endif
    // Preserve the contrast of narrow strokes when filtering the bitmap at small HUD sizes.
    float coverage = min(glyph.a * 1.6, 1.0);
    fragColor = vec4(glyph.rgb, coverage) * vertexColor * ColorModulator;
}
