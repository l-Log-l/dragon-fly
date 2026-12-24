// Волна, идущая по конструкции: блок подпрыгивает, кренится, садится и вздрагивает. Формулы и числа те же, что в Ripple.java.

const float DRAGONFLY_BEAT = DRAGONFLY_HOP + DRAGONFLY_SETTLE; // сколько он движется

// Сколько секунд назад она дошла до этой точки; меньше нуля — ещё не дошла.
float dragonfly_since(DragonflyShip it, vec3 at) {
    float far = min(distance(at, it.heart.xyz) / it.wave.x, 1.0);
    return it.heart.w - it.wave.y * pow(it.wave.z > 0.5 ? 1.0 - far : far, DRAGONFLY_EASE);
}

// Насколько вразнобой начинает этот блок.
float dragonfly_jitter(ivec3 cell, int way) {
    uint lot = uint(cell.x) * 73856093u ^ (way == 1 ? 0u : uint(cell.y)) * 19349663u ^ uint(cell.z) * 83492791u;
    lot = (lot ^ lot >> 13) * 1274126177u;
    return float(lot >> 24) * (DRAGONFLY_JITTER / 255.0);
}

// На сколько блоков он сошёл с места; меньше нуля — присел.
float dragonfly_hop(float since) {
    float part = since / DRAGONFLY_HOP, after = since - DRAGONFLY_HOP;
    if (since <= 0.0 || after >= DRAGONFLY_SETTLE) {
        return 0.0;
    }
    return part < 1.0 ? 4.0 * DRAGONFLY_HEIGHT * part * (1.0 - part)
        : -4.0 * DRAGONFLY_HEIGHT / (DRAGONFLY_HOP * DRAGONFLY_SPRING) * sin(DRAGONFLY_SPRING * after) * exp(-DRAGONFLY_DAMP * after);
}

// Как горят его кромки: вспыхивают на взлёте, остывают, пока он садится.
float dragonfly_heat(float since) {
    return smoothstep(0.0, 0.05, since) * (1.0 - smoothstep(0.5 * DRAGONFLY_HOP, DRAGONFLY_BEAT, since));
}

// Куда отлетела вершина, которая движется за блоком с серединой middle; up — куда он прыгает, from — где она от его середины.
vec3 dragonfly_leap(DragonflyShip it, vec3 middle, vec3 up, vec3 from, float since) {
    float hop = dragonfly_hop(since), high = dot(from, up);
    // приседая, он сжимается: низ стоит, верх опускается
    vec3 shift = up * hop * (hop < 0.0 ? clamp(high + 0.5, 0.0, 1.0) : 1.0);
    if (since > 0.0 && since < DRAGONFLY_HOP) {
        // в прыжке он переваливается через волну; то, что стоит на нём высоко, не наклоняется, а едет вбок
        vec3 lean = cross(up, middle - it.heart.xyz) * (it.wave.z > 0.5 ? -1.0 : 1.0);
        shift += cross(lean / max(length(lean), 0.01), from) * (DRAGONFLY_TILT * sin(6.2831853 * since / DRAGONFLY_HOP) / max(high, 1.0));
    }
    return shift;
}

// Место на грани, которая смотрит туда: по горизонтали и вверх.
vec2 dragonfly_face(vec3 normal, vec3 at) {
    vec3 size = abs(normal);
    return size.y > max(size.x, size.z) ? at.xz : size.x > size.z ? at.zy : at.xy;
}
