#version 330

// Плёнка клея вокруг склеенной области.

#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:globals.glsl>
#moj_import <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;
#ifdef DRAGONFLY_HAND
uniform sampler2D DepthSampler; // то, что уже нарисовано
#endif

in vec3 place;
in vec2 spot;
flat in vec2 size;
flat in vec4 coat;
flat in vec2 style;

out vec4 fragColor;

void main() {
#ifdef DRAGONFLY_HAND
    // рука уже нарисована, и просвечивать сквозь неё нечему
    if (texelFetch(DepthSampler, ivec2(gl_FragCoord.xy), 0).r < DRAGONFLY_HAND) {
        discard;
    }
#endif
    float time = GameTime * 1200.0;
    vec2 wide = max(fwidth(spot), 0.0001);

    // кромка шириной в пиксель картинки, а вдали — не тоньше полутора точек экрана
    vec2 inside = min(spot, size - spot);
    vec2 rim = clamp((max(vec2(1.0 / 16.0), 1.5 * wide) - inside) / wide + 0.5, 0.0, 1.0);
    float edge = max(rim.x, rim.y);
    if (style.y > 0.5) {
        // бегущие штрихи: в полблока, со скоростью блок в секунду
        vec2 dash = abs(fract(spot - time) - 0.5) * 2.0 - 0.5;
        vec2 lit = clamp(dash / (2.0 * wide) + 0.5, 0.0, 1.0);
        edge = max(rim.x * mix(0.2, 1.0, lit.y), rim.y * mix(0.2, 1.0, lit.x));
    }
    vec3 bright = mix(vec3(0.80, 0.82, 0.85), vec3(1.0, 0.80, 0.28), style.x) * coat.rgb;
    float clear = 1.0 - total_fog_value(fog_spherical_distance(place), fog_cylindrical_distance(place), FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd);

#ifdef DRAGONFLY_BEHIND
    fragColor = vec4(bright, min(0.25 * edge * coat.a, 1.0) * clear);
#else
    // мёд: вскользь его на пути взгляда больше, и он гуще
    vec3 facing = normalize(cross(dFdx(place), dFdy(place)));
    float skew = 1.0 - abs(dot(facing, normalize(place)));
    vec2 scale = vec2(TextureMat[0][0], TextureMat[1][1]), at = vec2(spot.x, -spot.y);
    vec3 honey = textureGrad(Sampler0, TextureMat[3].xy + fract(at) * scale, dFdx(at) * scale, dFdy(at) * scale).rgb;
    honey = mix(vec3(dot(honey, vec3(0.30, 0.59, 0.11))), honey, style.x) * coat.rgb;
    float film = 0.16 + 0.34 * skew * skew;

    // по мокрой плёнке изредка пробегает блик; он тоже из пикселей
    float gleam = fract((floor((spot.x + spot.y) * 16.0) / 16.0 - 12.0 * time) / 72.0) * 36.0;
    float shine = max(0.0, 1.0 - abs(gleam - 1.0));
    honey = mix(honey, vec3(1.0, 0.96, 0.84), 0.6 * shine);
    film += 0.15 * shine;

    fragColor = vec4(mix(honey, bright, edge), min(mix(film, 0.85, edge) * coat.a, 0.95) * clear);
#endif
}
