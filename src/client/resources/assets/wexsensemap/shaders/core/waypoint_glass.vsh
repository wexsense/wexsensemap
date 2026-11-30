#version 330

#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

in vec3 Position;
in vec2 UV0;
in vec4 Color;
in vec3 Normal;
in ivec2 UV1;
in ivec2 UV2;

out vec2 backdropUv;
out vec2 badgeUv;
flat out vec4 tint;
flat out float shade;
flat out float stroke;
flat out vec3 outlineTint;
#ifdef LIQUID_GLASS
flat out float opacity;
#endif
out vec2 mapOffset;
flat out vec2 mapShape;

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
