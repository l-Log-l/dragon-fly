#version 330

// Пыль, куски стекла и искры от ударов.

#ifdef DRAGONFLY_ISLE
#moj_import <dragonfly:isle.glsl>

uniform sampler2D Shadow;
#else
#moj_import <minecraft:fog.glsl>
#endif
#moj_import <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;     // клубы: свет справа, сверху, слева и сколько пыли на пути
uniform sampler2D DepthSampler; // то, что уже нарисовано

#ifdef DRAGONFLY_CANVAS
in vec4 seen;
#endif
in vec3 place;
in vec4 spot;
flat in float between;
flat in vec4 ink;
flat in vec3 lamp;
flat in float open;
flat in vec3 above;
flat in vec3 sunward;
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

#ifdef DRAGONFLY_CANVAS
// Шейдер-пак смешивает прозрачное в линейном свете, и там пыль плотнее, чем у самой игры. А самое тонкое он отбрасывает, и тающий клуб
// обрывался бы ступенькой. Поэтому тонкое редеет: чем прозрачнее, тем меньше в нём точек, но каждая ещё видна. Первыми уходят края и
// просветы, последней — сердцевина клуба; немного вразнобой, иначе у нового края встала бы ровная кромка.
float thinned(float film, float dust) {
    const float SEEN = 0.14; // всё, что прозрачнее 0,1, пак не рисует
    film *= 0.75 + 0.25 * film;
    if (film >= SEEN) {
        return film;
    }
    vec2 side = vec2(textureSize(Sampler0, int(grain)));
    vec2 at = floor(spot.xy * side);
    at.x = mod(at.x, side.x / float(DRAGONFLY_FRAMES)); // кадры сменяются, а точки остаются на местах
    float chance = abs(2.0 * fract(dot(at, vec2(0.7548776662, 0.5698402910))) - 1.0);
    return film > SEEN * mix(1.0 - dust * dust * dust * dust, chance, 0.3) ? SEEN : 0.0;
}
#endif

void main() {
    vec2 across = dFdx(spot.xy) * vec2(textureSize(Sampler0, 0)), down = dFdy(spot.xy) * vec2(textureSize(Sampler0, 0));
    float far = 0.5 * log2(max(max(dot(across, across), dot(down, down)), 1e-8));
    float film = ink.a;
    vec3 color = ink.rgb;
#ifdef DRAGONFLY_ISLE
    // глубину здесь не сверяет видеокарта: картинка та же самая, на которую она и ложится
    float gap = TextureMat[3].x / (2.0 * texelFetch(DepthSampler, ivec2(gl_FragCoord.xy), 0).r - 1.0 + TextureMat[3].y) - 1.0 / gl_FragCoord.w;
    if (gap <= 0.0) {
        discard;
    }
#endif
    if (marks.z < 0.5) {
        vec4 dust = mix(cloud(spot.xy, far), cloud(spot.zw, far), between);
        film *= smoothstep(marks.x, marks.x + 0.45, dust.a);
#ifndef DRAGONFLY_CANVAS
        if (film < 0.004) {
            discard;
        }
#endif
#ifdef DRAGONFLY_ISLE
        vec3 light = SkyInk.rgb * (0.5 + 0.7 * lit(dust, above)) + SunInk.rgb * 0.6 * lit(dust, sunward) * sunlight(Shadow, place, vec3(0.0));
        color = shown(pow(color, vec3(2.2)) * (light + lamps(place, vec3(0.0, 1.0, 0.0), 1.0)));
        film *= smoothstep(0.0, 1.0, gap / marks.y);
#else
        float sky = 0.42 + 0.40 * lit(dust, above), sun = 0.36 * TextureMat[0].w * open * open * lit(dust, sunward);
        // в белой пыли свет блуждает дольше, и теней в ней почти нет
        vec3 light = pow(sky + sun * TextureMat[1].xyz, vec3(1.0 - 0.6 * dot(color, vec3(0.3, 0.5, 0.2))));
        color *= min(lamp * light, vec3(1.0));

        // у земли и стен она тает, а не обрезается о них
#ifdef DRAGONFLY_CANVAS
        // точка холста на экране крупная и задевает края того, что ближе: туда, где её саму заслонят, смотреть нечего
        float own = max(seen.w, 0.01), high = seen.z / own;
        vec2 screen = clamp(seen.xy / own * 0.5 + 0.5, 0.0, 1.0) * (vec2(textureSize(DepthSampler, 0)) - 1.0);
        float deep = texelFetch(DepthSampler, ivec2(screen + 0.5), 0).r;
        float gap = abs(own * (FAR - high) / (FAR - (2.0 * deep - 1.0)) - own);
#else
        float own = 1.0 / gl_FragCoord.w, deep = texelFetch(DepthSampler, ivec2(gl_FragCoord.xy), 0).r;
        float gap = own * (FAR - (2.0 * gl_FragCoord.z - 1.0)) / (FAR - (2.0 * deep - 1.0)) - own;
#endif
        film *= smoothstep(0.0, 1.0, gap / marks.y);
        // и перед самым глазом: иначе один клуб закрыл бы весь экран
        film *= smoothstep(0.5, max(2.4, 1.5 * marks.y), length(place));
#ifdef DRAGONFLY_CANVAS
        film = thinned(film, dust.a);
#endif
#endif
    } else if (marks.w < 0.5) {
        // край у куска стекла светлее и плотнее середины, как у самого блока
        vec2 inside = min(spot.xy, 1.0 - spot.xy);
        film = min(inside.x, inside.y) < 0.2 ? max(film, 0.85) : film;
#ifdef DRAGONFLY_ISLE
        color = shown(pow(color, vec3(2.2)) * (SkyInk.rgb + SunInk.rgb * 0.5));
#else
        color *= lamp;
#endif
    }

#ifdef DRAGONFLY_CANVAS
    fragColor = vec4(color, film); // цвет нужен и там, где её нет: вдали соседние точки смешиваются
#else
#ifndef DRAGONFLY_ISLE
    color = apply_fog(vec4(color, 1.0), fog_spherical_distance(place), fog_cylindrical_distance(place), FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, FogColor).rgb;
#endif
    // то, что светится, прибавляется к тому, что за ним
    fragColor = vec4(color * film, film * (1.0 - 0.85 * marks.w));
#endif
}
