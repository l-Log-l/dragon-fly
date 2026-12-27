// Вставка в вершинный шейдер мира Sodium, перед его main: свет вершины он берёт уже вместе с конструкциями рядом.
#moj_import <dragonfly:ships.glsl>

// Угол этой области, 8×4×8 секций, от угла той секции, в которой глаз; w — где лежит, какие конструкции рядом с каждой; −1 — нигде никаких.
uniform ivec4 DragonflyRegion;

#ifdef DRAGONFLY_HOLD
out vec3 dragonfly_at;
flat out ivec4 dragonfly_near;
#endif

void dragonfly_init() {
    _vert_init();
    vec3 at = _vert_position + _get_draw_translation(_draw_id) + vec3(DragonflyRegion.xyz);
    ivec4 ships = DragonflyRegion.w < 0 ? ivec4(0) : ivec4(texelFetch(DragonflyLight, DragonflyRegion.w + int(_draw_id)) * 255.0 + 0.5);
    vec2 light = (_vert_tex_light_coord * 256.0 - 8.0) / 255.0;
    if (ships.x > 0 && min(light.x, light.y) < 239.5 / 255.0) { // иначе светится сам
        _vert_tex_light_coord = (dragonfly_shine(light, at, ships) * 255.0 + 8.0) / 256.0;
    }
#ifdef DRAGONFLY_HOLD
    dragonfly_at = at;
    dragonfly_near = ships;
#endif
}

#define _vert_init dragonfly_init
