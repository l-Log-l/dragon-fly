#version 330

// Пыль, куски стекла и искры от ударов.

#moj_import <minecraft:dynamictransforms.glsl>
#ifdef DRAGONFLY_ISLE
#moj_import <dragonfly:isle.glsl>
#else
#moj_import <minecraft:projection.glsl>

uniform sampler2D Sampler2;
#endif

in vec3 Position; // от глаза
in vec4 Color;
in vec2 UV0;      // поперёк кадра — от 0 до 1, вниз — по всей картинке
in ivec2 UV1;     // который кадр, в 1/256, с пометкой «крупный» и остальные пометки
in ivec2 UV2;     // сколько здесь света
in vec3 Normal;   // куда в мире смотрит правый край картинки

#ifdef DRAGONFLY_CANVAS
out vec4 seen; // где это место на экране
#endif
out vec3 place;
out vec4 spot;
flat out float between;
flat out vec4 ink;
flat out vec3 lamp;
flat out float open;
flat out vec3 above;
flat out vec3 sunward;
flat out float grain; // какая из копий картинки видна вблизи: у мелкого клуба точки вдвое крупнее
flat out vec4 marks; // сколько растаяло, мягкость края, без картинки ли, светится ли само

// направление мира — от самой картинки: вправо, вверх, к глазу
vec3 turned(vec3 way, vec3 side, vec3 top, vec3 face) {
    return vec3(dot(way, side), dot(way, top), dot(way, face));
}

void main() {
#ifdef DRAGONFLY_ISLE
    vec4 at = ModelViewMat * vec4(Position, 1.0); // на островке свет считают сами, и место нужно настоящее
    gl_Position = Eye * at;
    place = at.xyz;
#else
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    place = Position;
#endif
#ifdef DRAGONFLY_CANVAS
    // рисуется она в свою клетку холста: где та, счётом по 16 точек, и какой величины, записано вместо света лампы
    seen = gl_Position;
    int corner = gl_VertexID & 3;
    vec2 cell = vec2(UV2.x & 127, UV2.x >> 7 & 127) + float(1 << (UV2.x >> 14 & 3)) * vec2(corner == 1 || corner == 2, corner > 1);
    gl_Position = vec4(cell * 32.0 / float(DRAGONFLY_CANVAS) - 1.0, 0.0, 1.0);
#endif

    marks = vec4(float(UV1.y & 255) / 255.0, float(UV1.y >> 11 & 15) / 4.0, float(UV1.y >> 9 & 1), float(UV1.y >> 10 & 1));
    grain = float(1 - (UV1.x >> 12 & 1));
    float frame = float(UV1.x & 4095) / 256.0, now = min(floor(frame), float(DRAGONFLY_FRAMES - 2));
    spot = vec4((UV0.x + now) / float(DRAGONFLY_FRAMES), UV0.y, (UV0.x + now + 1.0) / float(DRAGONFLY_FRAMES), UV0.y);
    between = frame - now;
    if (marks.z > 0.5) {
        spot = UV0.xyxy;
    }

    ink = Color;
#if defined(DRAGONFLY_CANVAS) || defined(DRAGONFLY_ISLE)
    lamp = vec3(1.0); // лампы и тень мира на неё положит шейдер-пак
#else
    lamp = texelFetch(Sampler2, UV2 / 16, 0).rgb;
#endif
    open = float(UV2.y) / 240.0;

    vec3 face = TextureMat[2].xyz, side = normalize(Normal), top = cross(face, side) * ((UV1.y & 256) != 0 ? -1.0 : 1.0);
    above = turned(vec3(0.0, 1.0, 0.0), side, top, face);
    sunward = turned(TextureMat[0].xyz, side, top, face);
}
