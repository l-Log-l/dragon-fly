#version 330

// Блоки островка и дракон.

#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <dragonfly:isle.glsl>

uniform sampler2D Sampler0;
#ifndef ISLE_SHADE
uniform sampler2D Shadow;
#endif

in vec3 place;
in vec2 spot;
in vec4 ink;
flat in vec3 side;
flat in ivec3 what;

out vec4 fragColor;

void main() {
    // 0 — блок, 1 — растение: у него нет ни стороны, ни тени от неё, 2 — без картинки
    vec4 color = what.x == 2 ? vec4(1.0) : texture(Sampler0, spot);
    if (color.a < 0.3) {
        discard;
    }
#ifdef ISLE_SHADE
    fragColor = vec4(0.0);
#else
    vec3 base = pow(color.rgb * ink.rgb * ColorModulator.rgb, vec3(2.2));
    float plant = what.x == 1 ? 1.0 : 0.0, up = mix(side.y * 0.5 + 0.5, 0.8, plant), facing = mix(max(dot(side, Sun.xyz), 0.0), 0.75, plant);
    vec3 light = mix(GroundInk.rgb, SkyInk.rgb, up) * ink.a + lamps(place, side, plant) * (ink.a * 0.5 + 0.5);
    if (facing > 0.0) {
        light += SunInk.rgb * facing * sunlight(Shadow, place, mix(side, vec3(0.0, 1.0, 0.0), plant));
    }
    light = max(light, vec3(float(what.y) / 15.0 * 2.2));
    fragColor = vec4(shown(base * light), 1.0);
#endif
}
