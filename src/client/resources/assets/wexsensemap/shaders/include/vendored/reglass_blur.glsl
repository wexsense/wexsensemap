// Adapted from ReGlass program/blur.fsh at 352a67f8ccfbfaa709f60cc354d26ca4a5f3af78.
// Copyright (c) 2025 ReStudio By RedxAx. MIT; see META-INF/licenses/ReGlass.txt.
// The cropped HUD target folds the separable kernel into a small 3x3 Gaussian.
vec4 blurBackdrop(sampler2D scene, vec2 uv, vec2 texel) {
    const float centerWeight = 0.40;
    const float sideWeight = 0.30;
    vec2 stepUv = texel * 3.5;
    vec4 sum = texture(scene, uv) * (centerWeight * centerWeight);
    for (int i = -1; i <= 1; i += 2) {
        sum += texture(scene, uv + vec2(float(i) * stepUv.x, 0.0)) * (sideWeight * centerWeight);
        sum += texture(scene, uv + vec2(0.0, float(i) * stepUv.y)) * (sideWeight * centerWeight);
        for (int j = -1; j <= 1; j += 2) {
            sum += texture(scene, uv + vec2(float(i), float(j)) * stepUv) * (sideWeight * sideWeight);
        }
    }
    return sum;
}
