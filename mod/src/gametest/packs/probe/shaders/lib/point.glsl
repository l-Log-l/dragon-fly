// Точка чего угодно: свет игры, солнце с тенью, а у блока мира — ещё и всё, что пак о нём знает.
#define VIEW 0 // [0 1 2 3 4 5 6]

uniform sampler2D gtexture;
uniform sampler2D lightmap;
uniform sampler2D shadowtex0;
uniform mat4 gbufferModelViewInverse;
uniform mat4 shadowModelView;
uniform mat4 shadowProjection;
uniform vec3 shadowLightPosition;
uniform float alphaTestRef;

in vec2 uv;
in vec2 light;
in vec4 tint;
in vec3 spot;
in vec3 normal;
in vec3 across;
in vec4 middle;
flat in float block;

/* RENDERTARGETS: 0 */
layout(location = 0) out vec4 color;

const int shadowMapResolution = 4096;
const float shadowDistance = 64.0;
const float sunPathRotation = 35.0;

// Сколько солнца достаётся этой точке.
float sunlit(vec3 side) {
    vec3 sun = normalize(mat3(gbufferModelViewInverse) * shadowLightPosition);
    float facing = max(dot(side, sun), 0.0);
    vec3 cell = (shadowProjection * shadowModelView * vec4(spot + 0.06 * side, 1.0)).xyz * 0.5 + 0.5;
    return any(greaterThan(abs(cell - 0.5), vec3(0.5))) || texture(shadowtex0, cell.xy).r > cell.z - 0.0003 ? facing : 0.0;
}

void main() {
    color = texture(gtexture, uv) * tint;
    if (color.a < alphaTestRef) {
        discard;
    }
    vec3 side = length(normal) > 0.01 ? normalize(normal) : vec3(0.0, 1.0, 0.0);
    float sun = sunlit(side);
    vec3 lit = color.rgb * texture(lightmap, light).rgb * (0.55 + 0.45 * sun);
    vec3 way = side * 0.5 + 0.5, centre = middle.xyz + 0.5, kind = vec3(fract(block * 0.37), fract(block * 0.61), middle.w);
#if VIEW == 1
    color.rgb = mix(way, across * 0.5 + 0.5, step(0.5, fract(uv.x * 512.0)));
#elif VIEW == 2
    color.rgb = centre;
#elif VIEW == 3
    color.rgb = kind;
#elif VIEW == 4
    color.rgb = vec3(light, 0.0);
#elif VIEW == 5
    color.rgb = vec3(sun);
#elif VIEW == 6
    color.rgb *= texture(lightmap, light).rgb;
#elif defined WORLD
    // свет — ещё и отдельно: у лампы он и так белый, сколько бы неба на неё ни падало
    color.rgb = lit * 0.45 + 0.12 * (way + centre + kind) + 0.18 * vec3(light, 0.0);
#else
    color.rgb = lit;
#endif
}
