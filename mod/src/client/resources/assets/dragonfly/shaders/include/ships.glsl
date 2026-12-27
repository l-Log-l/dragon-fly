// Конструкции рядом и их свет. Точки мира отсчитаны от угла той секции, в которой глаз.

struct DragonflyShip {
    vec4 turn;       // поворот
    vec4 zero;       // её нуль; w — 1, если она стоит прямо: небо для неё там же, где и во дворе
    vec4 low;        // коробка её блоков; w — лампы мира вокруг, если их таблицы нет
    vec4 high;       // w — небо мира вокруг
    ivec4 own;       // таблица её собственного света: первая секция и место в буфере
    ivec4 ownSize;
    ivec4 around;    // таблица света мира вокруг неё
    ivec4 aroundSize;
    vec4 heart;      // откуда по ней идёт волна; w — сколько секунд
    vec4 wave;       // сколько блоков до дальнего угла, за сколько секунд она туда дойдёт, посадка ли это, на клею ли
};

layout(std140) uniform DragonflyShips {
    vec4 DragonflyShade; // затенение граней мира: по x, вверх, по z, вниз
    vec4 DragonflyHoney; // мёд в атласе блоков: два угла картинки
    DragonflyShip DragonflyFleet[64];
};

uniform samplerBuffer DragonflyLight;

const float DRAGONFLY_FULL = 240.0 / 255.0;
const vec4 DRAGONFLY_OUTSIDE = vec4(0.0, DRAGONFLY_FULL, DRAGONFLY_FULL, 0.0);
const int DRAGONFLY_DRY = 128, DRAGONFLY_SOLID = 255;

vec3 dragonfly_turn(vec4 turn, vec3 v) {
    return v + 2.0 * cross(turn.xyz, cross(turn.xyz, v) + turn.w * v);
}

vec3 dragonfly_back(vec4 turn, vec3 v) {
    return dragonfly_turn(vec4(-turn.xyz, turn.w), v);
}

// Насколько светла грань, которая смотрит туда: так её затеняет сама игра.
float dragonfly_shade(vec3 normal) {
    return dot(normal * normal, vec3(DragonflyShade.x, normal.y > 0.0 ? DragonflyShade.y : DragonflyShade.w, DragonflyShade.z));
}

// Клетка: лампа, небо, открытость, род — 1 у непрозрачной, около половины внутри корпуса. Все роды — в ShipLight.java.
vec4 dragonfly_cell(ivec3 cell, ivec4 low, ivec4 size, vec4 none) {
    ivec3 section = (cell >> 4) - low.xyz;
    if (any(lessThan(section, ivec3(0))) || any(greaterThanEqual(section, size.xyz))) {
        return none;
    }
    vec4 entry = texelFetch(DragonflyLight, low.w + (section.y * size.z + section.z) * size.x + section.x);
    int page = int(entry.x * 255.0 + 0.5) | int(entry.y * 255.0 + 0.5) << 8 | int(entry.z * 255.0 + 0.5) << 16;
    if (page == 0) {
        return none;
    }
    ivec3 at = cell & 15;
    return texelFetch(DragonflyLight, page << 12 | at.y << 8 | at.z << 4 | at.x);
}

int dragonfly_kind(ivec3 cell, ivec4 low, ivec4 size, int none) {
    return int(dragonfly_cell(cell, low, size, vec4(float(none) / 255.0)).w * 255.0 + 0.5);
}

// Среднее по восьми клеткам вокруг точки, кроме непрозрачных: у них своего света нет.
vec4 dragonfly_sample(vec3 at, ivec4 low, ivec4 size, vec4 none) {
    vec3 corner = floor(at - 0.5);
    vec3 part = at - 0.5 - corner;
    vec4 sum = vec4(0.0);
    float total = 0.0;
    for (int i = 0; i < 8; i++) {
        ivec3 next = ivec3(i & 1, i >> 1 & 1, i >> 2);
        vec3 weight = mix(1.0 - part, part, vec3(next));
        float much = weight.x * weight.y * weight.z;
        vec4 cell = dragonfly_cell(ivec3(corner) + next, low, size, none);
        if (cell.w < 0.75) {
            sum += cell * much;
            total += much;
        }
    }
    return total > 0.001 ? sum / total : vec4(0.0);
}

// Свет этого места вместе с конструкциями рядом: их лампы добавляют своё, а корпуса заслоняют небо.
//   ships — чьи номера, считая с единицы; 0 — больше нет
vec2 dragonfly_shine(vec2 light, vec3 at, ivec4 ships) {
    for (int i = 0; i < 4 && ships[i] > 0; i++) {
        DragonflyShip it = DragonflyFleet[ships[i] - 1];
        vec3 local = dragonfly_back(it.turn, at - it.zero.xyz);
        float away = length(max(max(it.low.xyz - local, local - it.high.xyz), 0.0)) / 15.0;
        if (away < 1.0) {
            vec4 its = dragonfly_sample(local, it.own, it.ownSize, DRAGONFLY_OUTSIDE);
            light = vec2(max(light.x, its.x), min(light.y, mix(its.y, DRAGONFLY_FULL, away)));
        }
    }
    return light;
}

#ifdef DRAGONFLY_HOLD
// Внутри ли корпуса это место мира и из того ли, чего там не видно: ни моря, ни травы, которая проросла бы сквозь пол. Твёрдое остаётся на
// месте всегда: корпус сквозь него не проходит, а пол дома без пола лежит ровно на краю его комнаты.
//   side — куда смотрит грань: чья она, видно по клетке сразу за ней
bool dragonfly_held(vec3 at, vec3 side, ivec4 ships) {
    for (int i = 0; i < 4 && ships[i] > 0; i++) {
        DragonflyShip it = DragonflyFleet[ships[i] - 1];
        int room = dragonfly_kind(ivec3(floor(dragonfly_back(it.turn, at - it.zero.xyz))), it.own, it.ownSize, 0);
        if (room < DRAGONFLY_DRY || room == DRAGONFLY_SOLID) {
            continue;
        }
        // далеко вокруг корпуса о клетках ничего не известно: там прячем только жидкость
        int owner = dragonfly_kind(ivec3(floor(at - 0.0005 * side)), it.around, it.aroundSize, DRAGONFLY_FLUID);
        if (owner != DRAGONFLY_SOLID && (owner & DRAGONFLY_HOLD) != 0 && (DRAGONFLY_HOLD == DRAGONFLY_FLUID || room > DRAGONFLY_DRY)) {
            return true;
        }
    }
    return false;
}
#endif
