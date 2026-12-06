#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;
layout(location = 2) in vec4 Color;
layout(location = 3) in vec3 Normal;
layout(location = 4) in vec2 UV3;

layout(location = 0) out vec2 terrainUv;
layout(location = 1) out vec2 panelUv;
layout(location = 2) flat out vec4 panelParams;
layout(location = 3) out vec2 backdropUv;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    terrainUv = UV0;
    panelUv = Normal.xy;
    panelParams = Color;
    backdropUv = UV3;
}
