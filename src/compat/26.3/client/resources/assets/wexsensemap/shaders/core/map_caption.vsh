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

layout(location = 0) out vec2 texCoord0;
layout(location = 1) out vec4 vertexColor;
layout(location = 2) out vec2 terrainUv;
layout(location = 3) out vec2 panelUv;
layout(location = 4) flat out vec4 panelParams;
layout(location = 5) out float panelKind;
layout(location = 6) out vec2 mapOffset;
layout(location = 7) flat out vec2 mapShape;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    texCoord0 = terrainUv = UV0;
    vertexColor = panelParams = Color;
    panelUv = Normal.xy;
    // Normal.z tags the quad material for the combined caption shader: 1 for the badge, 0 for glyphs.
    panelKind = Normal.z;
    mapOffset = vec2(UV1) * 0.25;
    mapShape = vec2(UV2) * 0.25;
}
