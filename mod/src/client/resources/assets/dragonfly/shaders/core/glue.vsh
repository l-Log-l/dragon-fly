#version 330

// Плёнка клея вокруг склеенной области.

#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

in vec3 Position; // от глаза
in vec4 Color;    // оттенок; вместо прозрачности — сила
in vec2 UV0;      // место на грани, в блоках
in ivec2 UV2;     // размеры грани, в блоках
in vec3 Normal;   // не нормаль: цвета ли она мёда и бегут ли по кромке штрихи

out vec3 place;
out vec2 spot;
flat out vec2 size;
flat out vec4 coat;
flat out vec2 style;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    place = Position;
    spot = UV0;
    size = vec2(UV2);
    coat = vec4(Color.rgb, Color.a * DRAGONFLY_STRONGEST);
    style = Normal.xy;
}
