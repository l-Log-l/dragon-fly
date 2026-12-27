#version 330 compatibility

uniform sampler2D colortex0;

in vec2 uv;

layout(location = 0) out vec4 color;

void main() {
    color = vec4(texture(colortex0, uv).rgb, 1.0);
}
