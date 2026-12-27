// Вставка в шейдер точек мира Sodium: внутри корпуса не видно ни моря, ни травы. До черты — перед его main, после — в самый конец.
#moj_import <dragonfly:ships.glsl>

in vec3 dragonfly_at;
flat in vec3 dragonfly_side;
flat in ivec4 dragonfly_near;

#define main dragonfly_main
//---
#undef main

void main() {
    // чья грань, на которой нет метки, видно только по ней самой: лицом она к нам
    vec3 side = cross(dFdx(dragonfly_at), dFdy(dragonfly_at));
    side = dragonfly_side == vec3(0.0) ? side / max(length(side), 1e-12) : dragonfly_side;
    dragonfly_main();
    if (dragonfly_held(dragonfly_at, side, dragonfly_near)) {
        discard;
    }
}
