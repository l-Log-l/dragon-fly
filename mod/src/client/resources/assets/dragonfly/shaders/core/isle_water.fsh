#version 330

// Вода островка: пруд с пеной у берега и кругами от упавшего, и водопад с края. Рисунок — в точках блока, как у самой игры.

#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <dragonfly:isle.glsl>

uniform sampler2D Shadow;

in vec3 place;
in vec2 spot;   // место в своей клетке
in vec4 ink;    // у глади в прозрачности — глубоко ли, у водопада: красное — где его нижний конец, зелёное — ложится ли он на что-то
flat in vec3 side;
flat in ivec3 what;

out vec4 fragColor;

const vec3 SHALLOW = vec3(0.115, 0.40, 0.40), DEEP = vec3(0.012, 0.115, 0.21), FOAM = vec3(0.82, 0.93, 0.92);

// как далеко до берега: стороны и углы, у которых он есть, записаны битами
float shore(vec2 at, int near) {
    vec2 other = 1.0 - at;
    float far = 1.0;
    if ((near & 1) != 0) far = min(far, at.y);
    if ((near & 2) != 0) far = min(far, other.y);
    if ((near & 4) != 0) far = min(far, at.x);
    if ((near & 8) != 0) far = min(far, other.x);
    if ((near & 16) != 0) far = min(far, length(at));
    if ((near & 32) != 0) far = min(far, length(vec2(other.x, at.y)));
    if ((near & 64) != 0) far = min(far, length(vec2(at.x, other.y)));
    if ((near & 128) != 0) far = min(far, length(other));
    return far;
}

void main() {
    // двенадцать картинок в секунду: плавная вода рядом с точками блоков смотрелась бы чужой
    float time = floor(Sun.w * 12.0) / 12.0;
    vec3 day = SkyInk.rgb * 0.95 + SunInk.rgb * 0.55 * sunlight(Shadow, place, vec3(0.0, 1.0, 0.0)) + lamps(place, vec3(0.0, 1.0, 0.0), 0.0);
    vec3 color;
    float solid;
    if (what.x == 1) {
        // водопад: у каждой струйки своя скорость и своё начало
        float line = floor((place.x + place.z) * 16.0), own = hash(vec2(line, 3.0)), down = floor(-place.y * 16.0) / 16.0;
        float flow = noise(vec2(line * 0.37, down * 1.4 - time * (5.0 + own * 2.0))) * 0.65 + noise(vec2(line * 1.7, down * 3.1 - time * 7.5)) * 0.35;
        color = mix(vec3(0.10, 0.33, 0.42), vec3(0.34, 0.62, 0.70), step(0.42, flow));
        color = mix(color, FOAM, step(0.62, flow) * 0.85);
        color = mix(color, FOAM, step(spot.y, 1.5 / 16.0 + own * 2.0 / 16.0));
        // внизу рвётся на капли и тает, а если есть на что лечь — пенится
        float low = place.y - ink.r * 32.0, left = ink.g > 0.5 ? 1.0 : clamp(low / 6.5, 0.0, 1.0);
        color = mix(color, FOAM, ink.g * step(low, (2.0 + 3.0 * hash(vec2(line, floor(time * 8.0)))) / 16.0));
        solid = (0.55 + 0.35 * step(0.42, flow)) * smoothstep(0.0, 0.8, left) * step(hash(vec2(line, floor(down * 5.0 - time * 5.0))), left * 2.4 + 0.12);
    } else {
        vec2 at = floor(place.xz * 16.0) / 16.0;
        vec2 cell = floor(spot * 16.0) / 16.0 + 1.0 / 32.0;
        color = mix(SHALLOW, DEEP, ink.a);
        // рябь: две волны бегут навстречу, светлые жилки — где они сошлись
        float wave = noise(at * vec2(1.7, 2.6) + vec2(time * 0.55, time * 0.8)) + noise(at * vec2(3.3, 2.1) - vec2(time * 0.7, time * 0.3));
        color *= 1.0 + 0.30 * step(1.12, wave) - 0.18 * step(wave, 0.72);
        float shine = step(0.965, 1.0 - abs(wave - 1.0));
        color = mix(color, FOAM, shine * 0.30);
        // пена у берега дышит
        float far = shore(cell, what.z), foam = (1.4 + 1.6 * noise(at * 3.0 + vec2(time * 0.5, -time * 0.4)) + 0.6 * sin(time * 1.6 + at.x + at.y)) / 16.0;
        float white = step(far, foam);
        solid = mix(0.72, 0.86, ink.a);
        for (int i = 0; i < 4; i++) {
            float old = Rings[i].z, high = Rings[i].w * exp(-old * 1.8), off = distance(at + 1.0 / 32.0, Rings[i].xy);
            for (int j = 0; j < 3; j++) {
                float ring = old * 3.2 - float(j) * 0.55;
                white = max(white, step(0.04, high) * step(0.0, ring) * step(abs(off - ring), 0.045 + 0.05 * high) * step(hash(at * 16.0 + float(j)), high * 1.8));
            }
        }
        color = mix(color, FOAM, white * 0.85);
        solid = max(solid, white * 0.92);
    }
    fragColor = vec4(shown(color * day * 1.15) * solid, solid);
}
