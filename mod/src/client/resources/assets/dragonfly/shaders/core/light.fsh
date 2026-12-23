// Вставка в шейдер точек мира: внутри корпуса море не видно, даже если оно стоит на том же месте.
#moj_import <dragonfly:ships.glsl>

in vec3 dragonfly_at;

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
    dragonfly_prepare();
    dragonfly_main();
}
