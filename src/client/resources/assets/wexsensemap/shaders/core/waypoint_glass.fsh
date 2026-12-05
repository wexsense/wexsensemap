#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <wexsensemap:vendored/mre_rounding.glsl>
#if defined(SCENE_GLASS) || defined(TERRAIN_GLASS)
#include <wexsensemap:vendored/reglass_blur.glsl>
#include <wexsensemap:hud_caption_glass.glsl>
uniform sampler2D Sampler0;
#endif
#ifdef OVER_SCENE
#include <wexsensemap:map_caption_clip.glsl>
#endif

layout(location = 0) in vec2 backdropUv;
layout(location = 1) in vec2 badgeUv;
layout(location = 2) flat in vec4 tint;
layout(location = 3) flat in float shade;
layout(location = 4) flat in float stroke;
layout(location = 5) flat in vec3 outlineTint;
#ifdef LIQUID_GLASS
layout(location = 8) flat in float opacity;
#endif
layout(location = 0) out vec4 fragColor;

void main() {
    vec2 outerHalf = 0.5 / max(fwidth(badgeUv), vec2(0.00001));
    vec2 point = (badgeUv - 0.5) * 2.0 * outerHalf;
#ifdef LIQUID_GLASS
    vec2 halfSize = max(outerHalf - 1.0, vec2(0.5));
    float radius = min(stroke, min(halfSize.x, halfSize.y));
#else
    vec2 halfSize = max(outerHalf - (stroke + 1.0), vec2(0.5));
    float radius = min(halfSize.x, halfSize.y) * 0.52;
#endif
    float dist = rdist(point, halfSize, vec4(radius));
    float edge = max(0.001, 0.5 * fwidth(dist));
#ifdef LIQUID_GLASS
    float coverage = 1.0 - smoothstep(-edge, edge, dist);
#ifdef TERRAIN_GLASS
    vec2 dx = dFdx(backdropUv), dy = dFdy(backdropUv);
#endif
    if (coverage <= 0.0) discard;
    float bevel = smoothstep(-4.0, 0.0, dist);
    vec2 corner = halfSize - radius;
    vec2 outside = point - clamp(point, -corner, corner);
    vec2 inside = abs(point) - halfSize;
    vec2 sideNormal = inside.x > inside.y ? vec2(sign(point.x), 0.0) : vec2(0.0, sign(point.y));
    float normalLength = length(outside);
    vec2 normal = normalLength > 0.0 ? outside / normalLength : sideNormal;
    vec3 color = tint.rgb;
#ifdef TERRAIN_GLASS
    vec2 refracted = backdropUv - (dx * normal.x - dy * normal.y) * (4.0 * bevel);
    vec4 backdrop = blurBackdrop(Sampler0, refracted, vec2(length(dx), length(dy)));
    backdrop.rgb *= shade;
    vec4 glass = hudCaptionGlass(tint, dist, badgeUv.y, backdrop);
    color = mix(tint.rgb, glass.rgb, glass.a);
#endif
    float light = dot(normal, vec2(-0.6, -0.8));
    float rim = smoothstep(-1.35, 0.0, dist) * (0.065 + 0.28 * pow(max(0.0, light), 3.0));
    float gleam = 0.12 * bevel * pow(max(0.0, -light), 5.0);
    fragColor = vec4(mix(color, vec3(1.0), rim + gleam), coverage * opacity) * ColorModulator;
#else
    float coverage = 1.0 - smoothstep(-edge, edge, dist - stroke);
    float fill = stroke > 0.0 ? 1.0 - smoothstep(-edge, edge, dist) : 1.0;
    vec4 panel = tint;
#if defined(SCENE_GLASS) || defined(TERRAIN_GLASS)
    vec2 texel = vec2(length(dFdx(backdropUv)));
#ifdef OVER_SCENE
    float mapCoverage = mapClipCoverage();
#endif
#endif
    if (coverage <= 0.0) discard;

#if defined(SCENE_GLASS) || defined(TERRAIN_GLASS)
    vec4 backdrop = blurBackdrop(Sampler0, backdropUv, texel);
#ifdef SCENE_GLASS
    // Main render target alpha does not describe coverage of the world.
    backdrop.a = 1.0;
#endif
    backdrop.rgb *= shade;
    panel = hudCaptionGlass(tint, dist, badgeUv.y, backdrop);
#ifdef OVER_SCENE
    // Beyond the minimap rim the atlas is not visible; retain only the tint there.
    panel.rgb = mix(tint.rgb * tint.a, panel.rgb * panel.a, mapCoverage);
    panel.a = mix(tint.a, panel.a, mapCoverage);
    panel.rgb /= max(panel.a, 0.00001);
#endif
#endif
    float alpha = mix(tint.a, panel.a, fill);
    vec3 color = mix(outlineTint * tint.a, panel.rgb * panel.a, fill) / max(alpha, 0.00001);
    fragColor = vec4(color, coverage * alpha) * ColorModulator;
#endif
}
