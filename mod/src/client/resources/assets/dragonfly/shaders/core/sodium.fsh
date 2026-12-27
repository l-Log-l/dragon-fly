// Вставка в шейдер точек мира Sodium: внутри корпуса не видно ни моря, ни травы. До черты — перед его main, после — в самый конец.
#moj_import <dragonfly:ships.glsl>

in vec3 dragonfly_at;
flat in ivec4 dragonfly_near;

#define main dragonfly_main
//---
#undef main

void main() {
    // куда смотрит грань, Sodium не хранит, но видно её только с лица
    vec3 side = cross(dFdx(dragonfly_at), dFdy(dragonfly_at));
    dragonfly_main();
    if (dragonfly_held(dragonfly_at, side / max(length(side), 1e-12), dragonfly_near)) {
        discard;
    }
}
