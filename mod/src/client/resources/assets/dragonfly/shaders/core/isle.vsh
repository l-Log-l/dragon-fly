#version 330

// Островок в настройках: блоки, плот, ящики, дракон и вода.

#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <dragonfly:isle.glsl>

in vec3 Position;
in vec4 Color;  // оттенок; прозрачность — сколько света видит угол, а у воды — глубоко ли
in vec2 UV0;
in ivec2 UV1;   // x: что это, 4 бита, светится ли само, 4 бита, как качается, 4 бита; y — у воды: где рядом берег
in vec3 Normal;

out vec3 place;
out vec2 spot;
out vec4 ink;
flat out vec3 side;
flat out ivec3 what; // что это, светится ли, где берег

void main() {
    vec4 at = ModelViewMat * vec4(Position, 1.0);
    float sway = float(UV1.x >> 8 & 15) / 15.0;
    at.xz += vec2(sin(Sun.w * 1.7 + at.x * 0.7 + at.z * 0.9), cos(Sun.w * 1.3 + at.x * 0.8 - at.z * 0.5)) * 0.07 * sway;
    place = at.xyz;
    spot = UV0;
    ink = Color;
    side = normalize(mat3(ModelViewMat) * Normal);
    what = ivec3(UV1.x & 15, UV1.x >> 4 & 15, UV1.y);
#ifdef ISLE_SHADE
    gl_Position = Shade * at * vec4(2.0, 2.0, 2.0, 1.0) - vec4(1.0, 1.0, 1.0, 0.0);
#else
    gl_Position = Eye * at;
#endif
}
