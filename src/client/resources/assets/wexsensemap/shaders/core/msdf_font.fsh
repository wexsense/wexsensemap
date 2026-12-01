#version 330

// SPDX-License-Identifier: MIT
// The distance reconstruction uses the msdfgen reference example (Viktor Chlumsky).
// See META-INF/licenses/msdfgen-MIT.txt.

layout(std140) uniform DynamicTransforms {
    mat4 ModelViewMat;
    vec4 ColorModulator;
    vec3 ModelOffset;
    mat4 TextureMat;
};
layout(std140) uniform Projection {
    mat4 ProjMat;
};

#ifdef CLIP_TO_MAP
#moj_import <wexsensemap:vendored/mre_rounding.glsl>
#moj_import <wexsensemap:map_caption_clip.glsl>
#endif

uniform sampler2D Sampler0;

in vec2 texCoord0;
in vec4 vertexColor;
in vec2 panelUv;

out vec4 fragColor;

// Matches the -pxrange argument used for the Inter atlases.
const float DISTANCE_RANGE = 4.0;

float median(float r, float g, float b) {
    return max(min(r, g), min(max(r, g), b));
}

float coverage(vec2 uv, float pixelRange) {
    vec3 sample = texture(Sampler0, uv).rgb;
    return clamp((median(sample.r, sample.g, sample.b) - 0.5) * pixelRange + 0.5, 0.0, 1.0);
}

void main() {
    // Reference msdfgen range reconstruction: how many atlas pixels a screen pixel covers.
    vec2 unitRange = vec2(DISTANCE_RANGE) / vec2(textureSize(Sampler0, 0));
    vec2 uvPerPixel = max(fwidth(texCoord0), vec2(0.000001));
    float screenPxRange = 0.5 * dot(unitRange, 1.0 / uvPerPixel);
    vec2 atlasSpan = uvPerPixel / max(fwidth(panelUv), vec2(0.000001));
    vec2 low = texCoord0 - panelUv * atlasSpan;
    vec2 high = low + atlasSpan;
    vec2 x = 0.25 * dFdx(texCoord0), y = 0.25 * dFdy(texCoord0);

    float alpha;
    if (screenPxRange < 2.0) {
        // Sample four subpixels. Clamp the taps to this glyph to keep adjacent atlas tiles out.
        float tapRange = max(2.0 * screenPxRange, 1.0);
        alpha = 0.25 * (coverage(clamp(texCoord0 - x - y, low, high), tapRange)
                      + coverage(clamp(texCoord0 + x - y, low, high), tapRange)
                      + coverage(clamp(texCoord0 - x + y, low, high), tapRange)
                      + coverage(clamp(texCoord0 + x + y, low, high), tapRange));
    } else {
        alpha = coverage(texCoord0, screenPxRange);
    }
#ifdef CLIP_TO_MAP
    alpha *= mapClipCoverage();
#endif
    if (alpha <= 0.002) {
        discard;
    }
    fragColor = vec4(vertexColor.rgb, vertexColor.a * alpha) * ColorModulator;
}
