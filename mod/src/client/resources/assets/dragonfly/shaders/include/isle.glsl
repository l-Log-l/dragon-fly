// Свет островка в настройках: солнце с мягкой тенью, небо, отсвет снизу и лампы.

layout(std140) uniform Isle {
    mat4 Eye;       // из мира островка — на холст
    mat4 Shade;     // и на карту теней, 0…1
    vec4 Sun;       // откуда светит; w — сколько секунд идёт время
    vec4 SunInk;    // w — насколько размыта тень, в долях карты
    vec4 SkyInk;
    vec4 GroundInk;
    vec4 Lamps[8];  // лампы парами: место и как далеко достаёт, цвет
    vec4 Rings[4];  // круги на воде: x, z, сколько им секунд, как высоки
};

float hash(vec2 at) {
    vec3 mixed = fract(at.xyx * 0.1031);
    mixed += dot(mixed, mixed.yzx + 33.33);
    return fract((mixed.x + mixed.y) * mixed.z);
}

float noise(vec2 at) {
    vec2 cell = floor(at), part = fract(at);
    part = part * part * (3.0 - 2.0 * part);
    return mix(mix(hash(cell), hash(cell + vec2(1.0, 0.0)), part.x), mix(hash(cell + vec2(0.0, 1.0)), hash(cell + 1.0), part.x), part.y);
}

// сколько солнца сюда доходит; пробы лежат спиралью, и в каждой точке холста она повёрнута по-своему: вместо ступеней выходит мелкая рябь, а её
// съедает уменьшение
float sunlight(sampler2D shadow, vec3 place, vec3 normal) {
    vec3 at = (Shade * vec4(place + normal * 0.05, 1.0)).xyz;
    float turn = 6.2831853 * fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715)))), light = 0.0;
    for (int i = 0; i < 12; i++) {
        float way = float(i) * 2.3999632 + turn;
        vec2 aside = vec2(cos(way), sin(way)) * sqrt((float(i) + 0.5) / 12.0) * SunInk.w;
        light += step(at.z - 0.0009, texture(shadow, at.xy + aside).r);
    }
    return light / 12.0;
}

// свет ламп; у травинки нет стороны, и она светлеет с любой
vec3 lamps(vec3 place, vec3 normal, float flatly) {
    vec3 light = vec3(0.0);
    for (int i = 0; i < 8; i += 2) {
        vec3 way = Lamps[i].xyz - place;
        float far = dot(way, way), reach = Lamps[i].w;
        if (far < reach * reach) {
            float facing = mix(max(dot(way, normal) / sqrt(far + 1e-6), 0.0), 0.6, flatly), left = 1.0 - far / (reach * reach);
            light += Lamps[i + 1].rgb * (facing * 0.85 + 0.15) * left * left / (1.0 + far * 0.35);
        }
    }
    return light;
}

// из настоящего света — в то, что видно на экране
vec3 shown(vec3 light) {
    return pow(clamp(light * (1.0 + light / 9.0) / (1.0 + light * 0.55) * 1.28, 0.0, 1.0), vec3(1.0 / 2.2));
}
