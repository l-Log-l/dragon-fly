// Вставка в вершинный шейдер мира Sodium или шейдер-пака, который его заменил, перед его main. Мир берёт свет вершины уже вместе с
// конструкциями рядом, а секции самих конструкций становятся здесь на свои места: все вместе, до 256 одной командой.
#moj_import <dragonfly:turn.glsl>
#ifndef DRAGONFLY_SHADOW
#moj_import <dragonfly:ships.glsl>
#moj_import <dragonfly:wave.glsl>
#endif

// Угол этой области, 8×4×8 секций, от угла той секции, в которой глаз; w — где лежит, какие конструкции рядом с каждой; −1 — нигде никаких;
// −2 — это не мир, а секции конструкций, и x — где начинаются записи о них.
uniform ivec4 DragonflyRegion;
// Записи о секциях конструкций, по четыре на каждую: их пишет Muster.java.
uniform isamplerBuffer DragonflyParts;

#ifdef DRAGONFLY_HOLD
out vec3 dragonfly_at;
flat out vec3 dragonfly_side; // куда смотрит грань; ноль — неизвестно
flat out ivec4 dragonfly_near;
#endif

// Ставит вершину конструкции на место.
//   row — где записи о её секции, spot — где вершина от клетки, в которой глаз
void dragonfly_stand(int row, vec4 turn, vec3 spot) {
    vec3 eye = intBitsToFloat(texelFetch(DragonflyParts, row + 2).xyz); // где глаз в этой клетке
    _vert_position = dragonfly_turn(turn, spot - eye);
    _draw_id = 0u; // место уже найдено, прибавлять к нему Sodium больше нечего
#ifdef DRAGONFLY_NORMAL
    irs_Normal = dragonfly_turn(turn, irs_Normal);
    irs_Tangent.xyz = dragonfly_turn(turn, irs_Tangent.xyz);
#endif
#ifdef DRAGONFLY_MIDDLE
    dragonfly_middle.xyz = dragonfly_turn(turn, dragonfly_middle.xyz);
#endif
}

#ifdef DRAGONFLY_SHADOW
// Тени мира пак рисует сам, а от конструкций ему нужны только места.
void dragonfly_init() {
    _vert_init();
    if (DragonflyRegion.w == -2) {
        int row = DragonflyRegion.x + int(_draw_id) * 4;
        dragonfly_stand(row, intBitsToFloat(texelFetch(DragonflyParts, row)), _vert_position + vec3(texelFetch(DragonflyParts, row + 1).xyz));
    }
}
#else

// Свет вершины, в долях от 255: 240 — полный. Sodium и паки записывают его по-разному.
#ifdef DRAGONFLY_PACK
#define DRAGONFLY_BAKED (_vert_tex_light_coord / 255.0)
#define DRAGONFLY_BAKE(light) max(light * 255.0, 8.0)
#else
#define DRAGONFLY_BAKED ((_vert_tex_light_coord * 256.0 - 8.0) / 255.0)
#define DRAGONFLY_BAKE(light) ((light * 255.0 + 8.0) / 256.0)
#endif

// Секция мира.
vec2 dragonfly_ground(vec2 light, bool glows, vec3 normal) {
    vec3 at = _vert_position + _get_draw_translation(_draw_id) + vec3(DragonflyRegion.xyz);
    ivec4 ships = DragonflyRegion.w < 0 ? ivec4(0) : ivec4(texelFetch(DragonflyLight, DragonflyRegion.w + int(_draw_id)) * 255.0 + 0.5);
#ifdef DRAGONFLY_HOLD
    dragonfly_at = at;
    dragonfly_side = normal;
    dragonfly_near = ships;
#endif
    return ships.x > 0 && !glows ? dragonfly_shine(light, at + 0.5 * normal, ships) : light;
}

// Секция конструкции: то же, что делает с ней light.vsh, но место и поворот у каждой свои.
vec2 dragonfly_aboard(vec2 baked, bool glows, vec3 normal, bool shaded) {
    int row = DragonflyRegion.x + int(_draw_id) * 4;
    vec4 turn = intBitsToFloat(texelFetch(DragonflyParts, row));
    ivec4 place = texelFetch(DragonflyParts, row + 1); // угол секции от клетки, в которой глаз; чья она и движет ли её волна
    ivec4 own = texelFetch(DragonflyParts, row + 3);   // угол секции от нуля конструкции; кто рядом
    vec3 local = _vert_position + vec3(own.xyz), spot = _vert_position + vec3(place.xyz);
    vec2 light = baked;
    if (shaded) {
        _vert_color.rgb *= dragonfly_shade(dragonfly_turn(turn, normal)) / dragonfly_shade(normal);
    }
    int number = place.w & 255;
    if (number == 0) {
        // ей не хватило места среди ближних: свет мира один на неё всю
        light = vec2(max(baked.x, float(own.w & 255) / 255.0), min(baked.y, float(own.w >> 8 & 255) / 255.0));
    } else {
        DragonflyShip it = DragonflyFleet[number - 1];
        if (!glows) {
            vec3 open = local + 0.5 * normal;
            vec4 its = dragonfly_sample(open, it.own, it.ownSize, DRAGONFLY_OUTSIDE);
            its.x = max(its.x, baked.x);
            its.y = it.zero.w > 0.5 ? baked.y : its.y;
            open = dragonfly_turn(it.turn, open) + it.zero.xyz;
            vec2 around = dragonfly_sample(open, it.around, it.aroundSize, vec4(it.low.w, it.high.w, 0.0, 0.0)).xy;
            around = dragonfly_shine(around, open, ivec4(own.w, own.w >> 8, own.w >> 16, own.w >> 24) & 255);
            light = vec2(max(its.x, min(around.x, its.z)), min(its.y, around.y));
        }
        if ((place.w & 512) != 0) {
            // издали отдельных блоков не видно, а с паком вблизи их не раздвинуть: вся секция идёт одной гладкой рябью и чуть накаляется
            float since = dragonfly_since(it, local), heat = dragonfly_heat(since);
            vec3 away = local - it.heart.xyz;
            spot += away / max(length(away), 1.0) * DRAGONFLY_SWAY * dragonfly_hop(since);
            _vert_color.rgb = mix(_vert_color.rgb, it.wave.w > 0.5 ? vec3(1.0, 0.76, 0.20) : vec3(1.0, 0.55, 0.30), 0.35 * heat);
            light.x = max(light.x, 0.9 * heat);
        }
    }
    dragonfly_stand(row, turn, spot);
#ifdef DRAGONFLY_HOLD
    dragonfly_at = vec3(0.0);
    dragonfly_side = vec3(0.0);
    dragonfly_near = ivec4(0);
#endif
    return glows ? baked : light;
}

void dragonfly_init() {
    _vert_init();
    int mark = int(a_LightAndData.z >> 3u) & 31, side = (mark & 7) - 1; // так их пишет SodiumLight.mark: стороны — в порядке ModelQuadFacing
    vec3 normal = side < 0 ? vec3(0.0) : vec3(equal(ivec3(side % 3), ivec3(0, 1, 2))) * (side < 3 ? 1.0 : -1.0);
    vec2 baked = DRAGONFLY_BAKED;
    bool glows = (mark & 16) != 0;
    vec2 light = DragonflyRegion.w == -2 ? dragonfly_aboard(baked, glows, normal, side >= 0 && (mark & 8) == 0) : dragonfly_ground(baked, glows, normal);
    if (light != baked) {
        _vert_tex_light_coord = DRAGONFLY_BAKE(light);
    }
}
#endif

#define _vert_init dragonfly_init
