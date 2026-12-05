#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <wexsensemap:portrait_sampling.glsl>
#include <wexsensemap:portrait_rounding.glsl>

uniform sampler2D Sampler0;
layout(location = 0) in vec2 texCoord0;
layout(location = 1) in vec4 vertexColor;
layout(location = 0) out vec4 fragColor;

void main() {
    vec2 textureExtent = vec2(textureSize(Sampler0, 0));
    vec2 texel = texCoord0 * textureExtent;
    vec2 footprint = max(fwidth(texel), vec2(0.0001));
    float coverage;
    vec4 color = sampleRectPortrait(Sampler0, texel, footprint, coverage) * vertexColor;
#ifdef RADAR_PROJECTED_PORTRAIT
    // All faces and layers share the same rounding mask.
    coverage = min(coverage, portraitCoverage(2.0 * portraitPosition));
#elif !defined(RADAR_PREMULTIPLIED)
    if (portraitRounding != 0.0) {
        vec2 size = vec2(texelBounds.zw - texelBounds.xy + 1);
        vec2 position = 2.0 * (texel - vec2(texelBounds.xy)) / size - 1.0;
        coverage = portraitCoverage(position);
    }
#endif
#ifdef RADAR_PREMULTIPLIED
    color.rgb *= coverage;
#endif
    color.a *= coverage;
    if (color.a == 0.0) discard;
#ifdef RADAR_WARDEN
    // Lift dark details without changing their coverage.
    vec3 shadows = 1.0 - color.rgb;
    color.rgb *= 1.0 + 2.5 * shadows * shadows;
#endif
    fragColor = color * ColorModulator;
}
