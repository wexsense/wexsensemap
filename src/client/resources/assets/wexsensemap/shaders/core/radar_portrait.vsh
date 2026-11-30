#version 330

#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

in vec3 Position;
in vec2 UV0;
in vec4 Color;
in ivec2 UV1;
in ivec2 UV2;
in vec3 Normal;

out vec2 texCoord0;
out vec4 vertexColor;
flat out ivec4 texelBounds;
out vec2 portraitPosition;
flat out float portraitRounding;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    texCoord0 = UV0;
    vertexColor = Color;
    texelBounds = ivec4(UV1, UV2) & ivec4(0xffff);
    portraitPosition = Normal.xy;
    portraitRounding = Normal.z;
}
