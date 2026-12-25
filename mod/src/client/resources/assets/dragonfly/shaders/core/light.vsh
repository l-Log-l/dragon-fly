// Вставка в вершинный шейдер мира: своими словами — в docs/minecraft.md. До черты — перед его main, после — в самый конец.
#moj_import <dragonfly:ships.glsl>
#ifdef DRAGONFLY_WAVE
#moj_import <dragonfly:wave.glsl>

out vec3 dragonfly_rim; // место на грани, в блоках, и жар
#endif

out vec3 dragonfly_at;
flat out vec3 dragonfly_side; // куда смотрит грань мира

vec3 dragonfly_position;
vec2 dragonfly_uv;
ivec2 dragonfly_light;
vec4 dragonfly_color;

float dragonfly_shade(vec3 normal) {
    return dot(normal * normal, vec3(DragonflyShade.x, normal.y > 0.0 ? DragonflyShade.y : DragonflyShade.w, DragonflyShade.z));
}

#ifdef DRAGONFLY_WAVE
// Двигает вершину вместе с волной.
//   at   — где она от нуля конструкции, normal — куда смотрит её грань;
//   open — клетка, свет которой на неё падает: у грани между блоками она своя.
// Возвращает, была ли эта грань спрятана между блоками: своего света у таких нет.
bool dragonfly_ride(DragonflyShip it, vec3 at, vec3 normal, inout vec3 open) {
    if ((DragonflyCorner.w & 512) != 0) {
        // издали отдельных блоков не видно: вся секция идёт одной гладкой рябью
        float since = dragonfly_since(it, at);
        vec3 away = at - it.heart.xyz;
        dragonfly_position += away / max(length(away), 1.0) * 0.5 * dragonfly_hop(since);
        dragonfly_rim = vec3(dragonfly_face(normal, at), dragonfly_heat(since));
        return false;
    }

    // в старших битах света — за каким блоком она движется и куда: так их пишет Loose.java
    int mark = (UV2.x >> 8 & 255) | (UV2.y & 65280), cell = mark % 5832, way = mark / 5832, axis = way >> 1;
    ivec3 root = DragonflyCorner.xyz + ivec3(cell % 18, cell / 18 % 18, cell / 324) - 1;
    vec3 middle = vec3(root) + 0.5, up = way > 5 ? vec3(0.0) : vec3(axis == 2, axis == 0, axis == 1) * float((way & 1) * 2 - 1);
    float since = dragonfly_since(it, middle) - dragonfly_jitter(root, way);
    dragonfly_light = UV2 & 255;
    dragonfly_position += dragonfly_leap(it, middle, up, at - middle, since);
    dragonfly_rim = vec3(dragonfly_face(normal, at), way > 5 ? 0.0 : dragonfly_heat(since));
    if (dragonfly_light.x <= 240) {
        return false;
    }

    // Грань между блоками. Пока оба соседа стоят, её всё равно не видно: стянутая в точку, она ничего не стоит.
    float gap = it.wave.y * pow(1.0 / it.wave.x, DRAGONFLY_EASE) + DRAGONFLY_JITTER;
    if (since < -gap || since > DRAGONFLY_BEAT + gap) {
        dragonfly_position = vec3(0.0);
    }
    open = middle + up;
    vec3 tint = dragonfly_color.rgb / max(max(dragonfly_color.r, dragonfly_color.g), max(dragonfly_color.b, 0.01));
    if (it.wave.w > 0.5 && dragonfly_light.x == 255) {
        // склеено: за блоком тянется мёд; когда блок сел, шов темнеет, иначе последняя дрожь рассыпала бы по нему искры
        vec2 face = clamp(dragonfly_face(normal, at - vec3(root)), 0.002, 0.998);
        float warm = 1.0 - smoothstep(DRAGONFLY_HOP, DRAGONFLY_BEAT, since);
        dragonfly_uv = mix(DragonflyHoney.xy, DragonflyHoney.zw, vec2(face.x, 1.0 - face.y));
        dragonfly_light.x = int(180.0 * warm);
        tint = vec3(0.35 + 0.65 * warm);
    } else {
        dragonfly_light.x = 0;
    }
    dragonfly_color.rgb = tint * dragonfly_shade(normal);
    return true;
}
#endif

void dragonfly_prepare() {
    dragonfly_position = Position;
    dragonfly_uv = UV0;
    dragonfly_light = UV2;
    dragonfly_color = Color;

    int owner = DragonflyCorner.w & 255;
    float size = length(Normal);
    vec3 normal = size > 0.0 ? Normal / size : vec3(0.0);
    vec3 at = Position + vec3(DragonflyCorner.xyz);
    vec3 open = at + 0.5 * normal;
    bool hidden = false;
    dragonfly_side = normal;
#ifdef DRAGONFLY_WAVE
    dragonfly_rim = vec3(0.0);
    if (DragonflyCorner.w > 255) {
        hidden = dragonfly_ride(DragonflyFleet[owner - 1], at, normal, open);
    }
#endif

    vec2 baked = vec2(dragonfly_light) / 255.0;
    vec2 around = baked;
    vec4 own = DRAGONFLY_OUTSIDE;
    if (owner > 0) {
        DragonflyShip it = DragonflyFleet[owner - 1];
        own = dragonfly_sample(open, it.own, it.ownSize, DRAGONFLY_OUTSIDE);
        own.x = max(own.x, baked.x);
        own.y = it.zero.w > 0.5 && !hidden ? baked.y : own.y;
        at = dragonfly_turn(it.turn, at) + it.zero.xyz;
        open = dragonfly_turn(it.turn, open) + it.zero.xyz;
        // у граней, которые игра не затеняет, нормаль короче
        vec3 world = dragonfly_turn(it.turn, normal);
        if (size > 0.75) {
            dragonfly_color.rgb *= dragonfly_shade(world) / dragonfly_shade(normal);
        }
        around = dragonfly_sample(open, it.around, it.aroundSize, vec4(it.low.w, it.high.w, 0.0, 0.0)).xy;
    }
    dragonfly_at = at;
    if (dragonfly_light.x >= 240 && dragonfly_light.y >= 240) {
        return; // светится сам
    }

    for (int i = 0; i < 4 && DragonflyNear[i] > 0; i++) {
        DragonflyShip it = DragonflyFleet[DragonflyNear[i] - 1];
        vec3 local = dragonfly_back(it.turn, open - it.zero.xyz);
        float away = length(max(max(it.low.xyz - local, local - it.high.xyz), 0.0)) / 15.0;
        if (away < 1.0) {
            vec4 its = dragonfly_sample(local, it.own, it.ownSize, DRAGONFLY_OUTSIDE);
            around = vec2(max(around.x, its.x), min(around.y, mix(its.y, DRAGONFLY_FULL, away)));
        }
    }
    vec2 light = owner > 0 ? vec2(max(own.x, min(around.x, own.z)), min(own.y, around.y)) : around;
    dragonfly_light = ivec2(light * 255.0 + 0.5);
}

#define Position dragonfly_position
#define UV0 dragonfly_uv
#define UV2 dragonfly_light
#define Color dragonfly_color
#define main dragonfly_main
//---
#undef main
#undef Color
#undef UV2
#undef UV0
#undef Position

void main() {
    dragonfly_prepare();
    dragonfly_main();
}
