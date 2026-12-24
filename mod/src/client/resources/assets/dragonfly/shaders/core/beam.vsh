#version 330

// Луч грави-пушки.

#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

in vec3 Position; // от глаза
in vec2 UV0;      // поперёк грани и вдоль луча, в блоках
in ivec2 UV2;     // сколько до дула и до ноши, в 1/64 блока
in vec3 Normal;   // не нормаль: сердцевина это или оболочка

out vec3 place;
out vec2 spot;
out vec2 ends;
flat out float core;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    place = Position;
    spot = UV0;
    ends = vec2(UV2) / 64.0;
    core = Normal.x;
}
