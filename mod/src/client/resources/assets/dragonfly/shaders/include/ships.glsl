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

layout(std140) uniform DragonflySection {
    ivec4 DragonflyCorner; // угол секции, у конструкции — от её нуля; w — чья она, считая с единицы; ещё 256 или 512 — её движет волна
    ivec4 DragonflyNear;   // конструкции рядом, считая с единицы; 0 — больше нет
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
