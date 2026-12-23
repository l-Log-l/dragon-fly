// Вставка в вершинный шейдер мира: своими словами — в docs/minecraft.md. До черты — перед его main, после — в самый конец.
#moj_import <dragonfly:ships.glsl>

out vec3 dragonfly_at;

ivec2 dragonfly_light;
vec4 dragonfly_color;

float dragonfly_shade(vec3 normal) {
    return dot(normal * normal, vec3(DragonflyShade.x, normal.y > 0.0 ? DragonflyShade.y : DragonflyShade.w, DragonflyShade.z));
}

void dragonfly_prepare() {
    dragonfly_light = UV2;
    dragonfly_color = Color;

    float size = length(Normal);
    vec3 normal = size > 0.0 ? Normal / size : vec3(0.0);
    vec3 at = Position + vec3(DragonflyCorner.xyz);
    vec2 baked = vec2(UV2) / 255.0;
    vec2 around = baked;
    vec4 own = DRAGONFLY_OUTSIDE;
    bool ship = DragonflyCorner.w > 0;

    if (ship) {
        DragonflyShip it = DragonflyFleet[DragonflyCorner.w - 1];
        own = dragonfly_sample(at + 0.5 * normal, it.own, it.ownSize, DRAGONFLY_OUTSIDE);
        own.x = max(own.x, baked.x);
        own.y = it.zero.w > 0.5 ? baked.y : own.y;
        at = dragonfly_turn(it.turn, at) + it.zero.xyz;
        // у граней, которые игра не затеняет, нормаль короче
        vec3 world = dragonfly_turn(it.turn, normal);
        if (size > 0.75) {
            dragonfly_color.rgb *= dragonfly_shade(world) / dragonfly_shade(normal);
        }
        normal = world;
        around = dragonfly_sample(at + 0.5 * normal, it.around, it.aroundSize, vec4(it.low.w, it.high.w, 0.0, 0.0)).xy;
    }
    dragonfly_at = at;
    if (UV2.x >= 240 && UV2.y >= 240) {
        return; // светится сам
    }

    for (int i = 0; i < 4 && DragonflyNear[i] > 0; i++) {
        DragonflyShip it = DragonflyFleet[DragonflyNear[i] - 1];
        vec3 local = dragonfly_back(it.turn, at + 0.5 * normal - it.zero.xyz);
        float away = length(max(max(it.low.xyz - local, local - it.high.xyz), 0.0)) / 15.0;
        if (away < 1.0) {
            vec4 its = dragonfly_sample(local, it.own, it.ownSize, DRAGONFLY_OUTSIDE);
            around = vec2(max(around.x, its.x), min(around.y, mix(its.y, DRAGONFLY_FULL, away)));
        }
    }
    vec2 light = ship ? vec2(max(own.x, min(around.x, own.z)), min(own.y, around.y)) : around;
    dragonfly_light = ivec2(light * 255.0 + 0.5);
}

#define UV2 dragonfly_light
#define Color dragonfly_color
#define main dragonfly_main
//---
#undef main
#undef Color
#undef UV2

void main() {
    dragonfly_prepare();
    dragonfly_main();
}
