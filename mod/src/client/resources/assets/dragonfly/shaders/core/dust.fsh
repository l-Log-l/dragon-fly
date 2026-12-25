#version 330

// Пыль, куски стекла и искры от ударов.

#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;     // клубы: свет справа, сверху, слева и сколько пыли на пути
uniform sampler2D DepthSampler; // то, что уже нарисовано

in vec3 place;
in vec4 spot;
flat in float between;
flat in vec4 ink;
flat in vec3 lamp;
flat in float open;
flat in vec3 above;
flat in vec3 sunny;
flat in float grain;
flat in vec4 marks;

out vec4 fragColor;

// чуть больше единицы: настолько до неё не достаёт глубина самого далёкого
const float FAR = 1.00013;

// Сколько света с этой стороны дошло до глаза. Стороны складываются квадратами: их сумма всегда единица.
float lit(vec4 dust, vec3 way) {
    vec3 part = way * way;
    float front = 0.45 + 0.55 * (dust.r + dust.g + dust.b) / 3.0; // светит из-за спины: тени только в складках
    float back = pow(1.0 - dust.a, 0.7);                          // светит навстречу: горят одни тонкие края
    return part.x * (way.x > 0.0 ? dust.r : dust.b) + part.y * (way.y > 0.0 ? dust.g : 1.0 - dust.g) + part.z * (way.z > 0.0 ? front : back);
}

// Вблизи у клуба видны точки, как у всех картинок игры, а вдали их сглаживают уменьшенные копии.
vec4 cloud(vec2 at, float far) {
    if (far > grain) {
        return textureLod(Sampler0, at, far);
    }
    vec2 side = vec2(textureSize(Sampler0, int(grain)));
    return textureLod(Sampler0, (floor(at * side) + 0.5) / side, grain);
}

void main() {
    vec2 across = dFdx(spot.xy) * vec2(textureSize(Sampler0, 0)), down = dFdy(spot.xy) * vec2(textureSize(Sampler0, 0));
    float far = 0.5 * log2(max(max(dot(across, across), dot(down, down)), 1e-8));
    float film = ink.a;
    vec3 color = ink.rgb;
    if (marks.z < 0.5) {
        vec4 dust = mix(cloud(spot.xy, far), cloud(spot.zw, far), between);
        film *= smoothstep(marks.x, marks.x + 0.45, dust.a);
        if (film < 0.004) {
            discard;
        }
        float sky = 0.42 + 0.40 * lit(dust, above), sun = 0.36 * TextureMat[0].w * open * open * lit(dust, sunny);
        // в белой пыли свет блуждает дольше, и теней в ней почти нет
        vec3 light = pow(sky + sun * TextureMat[1].xyz, vec3(1.0 - 0.6 * dot(color, vec3(0.3, 0.5, 0.2))));
        color *= min(lamp * light, vec3(1.0));

        // у земли и стен она тает, а не обрезается о них
        float own = 1.0 / gl_FragCoord.w, deep = texelFetch(DepthSampler, ivec2(gl_FragCoord.xy), 0).r;
        float gap = own * (FAR - (2.0 * gl_FragCoord.z - 1.0)) / (FAR - (2.0 * deep - 1.0)) - own;
        film *= smoothstep(0.0, 1.0, gap / marks.y);
        // и перед самым глазом: иначе один клуб закрыл бы весь экран
        film *= smoothstep(0.5, max(2.4, 1.5 * marks.y), length(place));
    } else if (marks.w < 0.5) {
        // край у куска стекла светлее и плотнее середины, как у самого блока
        vec2 inside = min(spot.xy, 1.0 - spot.xy);
        film = min(inside.x, inside.y) < 0.2 ? max(film, 0.85) : film;
        color *= lamp;
    }

    vec4 seen = apply_fog(vec4(color, 1.0), fog_spherical_distance(place), fog_cylindrical_distance(place), FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, FogColor);
    // то, что светится, прибавляется к тому, что за ним
    fragColor = vec4(seen.rgb * film, film * (1.0 - 0.85 * marks.w));
}
