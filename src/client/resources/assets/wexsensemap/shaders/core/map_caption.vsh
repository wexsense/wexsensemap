#version 330

#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

in vec3 Position;
in vec2 UV0;
in vec4 Color;
in vec3 Normal;
in ivec2 UV1;
in ivec2 UV2;

out vec2 texCoord0;
out vec4 vertexColor;
out vec2 terrainUv;
out vec2 panelUv;
flat out vec4 panelParams;
out float panelKind;
out vec2 mapOffset;
flat out vec2 mapShape;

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
