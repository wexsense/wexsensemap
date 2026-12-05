#include <wexsensemap:vendored/mre_rounding.glsl>

layout(location = 3) in vec2 portraitPosition;
layout(location = 4) flat in float portraitRounding;

float portraitCoverage(vec2 position) {
    if (portraitRounding == 0.0) return 1.0;
    // Use physical pixels so a flat portrait gets rounded corners, not an elliptical crop.
    vec2 halfSize = 1.0 / max(fwidth(position), vec2(0.0001));
    float radius = min(halfSize.x, halfSize.y) * portraitRounding;
    float dist = rdist(position * halfSize, halfSize, vec4(radius));
    return 1.0 - smoothstep(-0.5, 0.5, dist);
}
