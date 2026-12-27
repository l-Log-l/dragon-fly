#version 330

// Луч грави-пушки.

#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:globals.glsl>
#moj_import <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;
#ifdef DRAGONFLY_HAND
uniform sampler2D DepthSampler; // то, что уже нарисовано
#endif

in vec3 place;
in vec2 spot;
in vec2 ends;
flat in float core;

out vec4 fragColor;

void main() {
#ifdef DRAGONFLY_HAND
    // рука уже нарисована, и просвечивать сквозь неё нечему
    if (texelFetch(DepthSampler, ivec2(gl_FragCoord.xy), 0).r < DRAGONFLY_HAND) {
        discard;
    }
#endif
    float time = GameTime * 1200.0;

    // пиксели аметиста текут к ноше; вдали они мельче точки экрана, и там их сглаживают уменьшенные копии картинки
    vec2 scale = vec2(TextureMat[0][0], TextureMat[1][1]), at = vec2(spot.x, spot.y - 5.0 * time);
    vec3 crystal = textureGrad(Sampler0, TextureMat[3].xy + fract(at) * scale, dFdx(at) * scale, dFdy(at) * scale).rgb;

    // а по ним бегут толчки: резкий перед и тающий хвост, тоже из пикселей
    float beat = fract((floor(spot.y * 16.0) / 16.0 - 16.0 * time) / 5.0);
    float pulse = beat * beat * beat;

    vec3 light;
    float film;
    if (core > 0.5) {
        light = mix(crystal * 1.6, vec3(1.0, 0.92, 1.0), 0.55 + 0.45 * pulse);
        film = 0.92;
    } else {
        light = crystal * 1.35 + vec3(0.30, 0.16, 0.34) * pulse;
        film = 0.30 + 0.45 * pulse;
    }
    // у самого дула он только рождается, а перед самым глазом тает: иначе, пройдя рядом, закрыл бы пол-экрана
    film *= clamp(ends.x * 8.0, 0.0, 1.0) * smoothstep(0.4, 1.0, length(place));
#ifdef DRAGONFLY_CANVAS
    // туман и сияние — дело шейдер-пака
    fragColor = vec4(min(light, vec3(1.0)), core > 0.5 ? 1.0 : film);
#else
    film *= 1.0 - total_fog_value(fog_spherical_distance(place), fog_cylindrical_distance(place), FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd);
#ifdef DRAGONFLY_BEHIND
    film *= 0.3;
#endif

    fragColor = vec4(min(light, vec3(1.2)) * film, 0.75 * film);
#endif
}
