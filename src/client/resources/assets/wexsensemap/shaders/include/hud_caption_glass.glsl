// Shared material for radar nameplates, waypoint badges and distance tooltips.
// The blurred backdrop is premultiplied, so gaps in the terrain atlas do not darken the glass.
vec4 hudCaptionGlass(vec4 tint, float distance, float panelY, vec4 backdrop) {
    float density = tint.a;
    float rim = (1.0 - smoothstep(0.5, 2.5, abs(distance))) * (1.0 - 0.68 * panelY);
    vec3 pigment = mix(tint.rgb, vec3(1.0), rim * 0.26 * (1.0 - density));
    float blur = (1.0 - density) * min(1.0, 4.0 * density);
    float alpha = density + blur * backdrop.a;
    return vec4((density * pigment + blur * backdrop.rgb) / max(alpha, 0.00001), alpha);
}
