// Вставка в шейдер точек мира: внутри корпуса море не видно, даже если оно стоит на том же месте, а блоки, по которым идёт волна, горят по кромкам.
#moj_import <dragonfly:ships.glsl>

in vec3 dragonfly_at;

#ifdef DRAGONFLY_WAVE
in vec3 dragonfly_rim;

// Сколько полосок шириной в две шестнадцатых лежит левее этого места, если они в начале каждого блока.
vec2 dragonfly_stripes(vec2 at) {
    return floor(at) / 8.0 + min(fract(at), 0.125);
}

// Какую долю точки экрана занимают кромки блоков шириной в пиксель их картинки. Это точное среднее, а не ступенька: вблизи линия чёткая,
// а вдали, где она тоньше точки, не рябит, а бледнеет.
float dragonfly_edge(vec2 at, vec2 wide) {
    vec2 line = (dragonfly_stripes(at + 0.0625 + 0.5 * wide) - dragonfly_stripes(at + 0.0625 - 0.5 * wide)) / wide;
    return 1.0 - (1.0 - line.x) * (1.0 - line.y);
}
#endif

void dragonfly_prepare() {
#ifdef DRAGONFLY_HOLD
    for (int i = 0; i < 4 && DragonflyCorner.w == 0 && DragonflyNear[i] > 0; i++) {
        DragonflyShip it = DragonflyFleet[DragonflyNear[i] - 1];
        ivec3 cell = ivec3(floor(dragonfly_back(it.turn, dragonfly_at - it.zero.xyz)));
        float kind = dragonfly_cell(cell, it.own, it.ownSize, DRAGONFLY_OUTSIDE).w;
        if (kind > 0.25 && kind < 0.75) {
            discard;
        }
    }
#endif
}

#define main dragonfly_main
//---
#undef main

void main() {
#ifdef DRAGONFLY_WAVE
    vec2 wide = max(fwidth(dragonfly_rim.xy), 0.001);
#endif
    dragonfly_prepare();
    dragonfly_main();
#ifdef DRAGONFLY_WAVE
    if (dragonfly_rim.z > 0.0) {
        vec3 ember = DragonflyFleet[(DragonflyCorner.w & 255) - 1].wave.w > 0.5 ? vec3(1.0, 0.76, 0.20) : vec3(1.0, 0.55, 0.30);
        float glow = dragonfly_rim.z * (0.10 + 0.75 * dragonfly_edge(dragonfly_rim.xy, wide));
        vec4 lit = apply_fog(vec4(ember, 1.0), sphericalVertexDistance, cylindricalVertexDistance, FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, FogColor);
        fragColor = vec4(mix(fragColor.rgb, lit.rgb, glow), max(fragColor.a, glow));
    }
#endif
}
