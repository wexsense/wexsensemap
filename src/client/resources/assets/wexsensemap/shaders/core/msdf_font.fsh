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

out vec4 fragColor;

// Matches the -pxrange argument used for the Inter atlases.
const float DISTANCE_RANGE = 4.0;

float median(float r, float g, float b) {
    return max(min(r, g), min(max(r, g), b));
}

void main() {
    vec3 sample = texture(Sampler0, texCoord0).rgb;
    float signedDistance = median(sample.r, sample.g, sample.b);

    // Reference msdfgen range reconstruction: how many atlas pixels a screen pixel covers.
    vec2 unitRange = vec2(DISTANCE_RANGE) / vec2(textureSize(Sampler0, 0));
    vec2 screenTexSize = 1.0 / max(fwidth(texCoord0), vec2(0.000001));
    float screenPxRange = max(0.5 * dot(unitRange, screenTexSize), 1.0);

    float edgeDistance = (signedDistance - 0.5) * screenPxRange;
    float alpha = clamp(edgeDistance + 0.5, 0.0, 1.0);
#ifdef CLIP_TO_MAP
    alpha *= mapClipCoverage();
#endif
    if (alpha <= 0.002) {
        discard;
    }
    fragColor = vec4(vertexColor.rgb, vertexColor.a * alpha) * ColorModulator;
}
