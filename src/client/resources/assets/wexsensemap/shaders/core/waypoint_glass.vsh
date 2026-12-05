#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;
layout(location = 2) in vec4 Color;
layout(location = 3) in ivec2 UV1;
layout(location = 4) in ivec2 UV2;
layout(location = 5) in vec3 Normal;

layout(location = 0) out vec2 backdropUv;
layout(location = 1) out vec2 badgeUv;
layout(location = 2) flat out vec4 tint;
layout(location = 3) flat out float shade;
layout(location = 4) flat out float stroke;
layout(location = 5) flat out vec3 outlineTint;
#ifdef LIQUID_GLASS
layout(location = 8) flat out float opacity;
#endif
layout(location = 6) out vec2 mapOffset;
layout(location = 7) flat out vec2 mapShape;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    backdropUv = UV0;
    badgeUv = Normal.xy;
    tint = Color;
    shade = Normal.z;
    outlineTint = vec3(UV2.x, (UV2.y >> 8) & 255, UV2.y & 255) / 255.0;
#ifdef LIQUID_GLASS
    opacity = float(UV1.y) / 100.0;
#endif
#ifdef OVER_SCENE
    stroke = 0.0;
#else
    stroke = float(UV1.x) / 256.0;
#endif
    mapOffset = vec2(UV1) * 0.25;
    mapShape = vec2(UV2) * 0.25;
}
