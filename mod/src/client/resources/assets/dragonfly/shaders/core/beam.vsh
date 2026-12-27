#version 330

// Луч грави-пушки.

#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

in vec3 Position; // от глаза
in vec4 Color;    // где он поперёк холста, если рисуют на нём
in vec2 UV0;      // поперёк грани и вдоль луча, в блоках
in ivec2 UV2;     // сколько до дула и до ноши, в 1/64 блока; на холсте вместо ноши — где он вдоль
in vec3 Normal;   // не нормаль: сердцевина это или оболочка

out vec3 place;
out vec2 spot;
out vec2 ends;
flat out float core;

void main() {
#ifdef DRAGONFLY_CANVAS
    gl_Position = vec4(vec2(Color.r * 255.0, UV2.y) / vec2(DRAGONFLY_WIDE, DRAGONFLY_HIGH) * 2.0 - 1.0, 0.0, 1.0);
#else
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
#endif
    place = Position;
    spot = UV0;
    ends = vec2(UV2) / 64.0;
    core = Normal.x;
}
