#version 330

#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

in vec3 Position;
in vec2 UV0;
in vec4 Color;
in vec3 Normal;

out vec2 terrainUv;
out vec2 panelUv;
flat out vec4 panelParams;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    terrainUv = UV0;
    panelUv = Normal.xy;
    panelParams = Color;
}
