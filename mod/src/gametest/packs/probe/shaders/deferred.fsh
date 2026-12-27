#version 330 compatibility

// Ничего не меняет. Но без единого прохода между непрозрачным и прозрачным Iris забывает сказать игре, что снял шейдер, и предмет в руке пропадает.

uniform sampler2D colortex0;

in vec2 uv;

/* RENDERTARGETS: 0 */
layout(location = 0) out vec4 color;

void main() {
    color = texture(colortex0, uv);
}
