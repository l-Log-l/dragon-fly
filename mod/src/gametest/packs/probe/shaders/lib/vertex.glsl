// Вершина чего угодно. WORLD — это блок мира: о нём паку известно больше.
uniform mat4 gbufferModelViewInverse;

out vec2 uv;
out vec2 light;
out vec4 tint;
out vec3 spot;       // где точка от глаза, в осях мира
out vec3 normal;
out vec3 across;     // вдоль чего идёт картинка
out vec4 middle;     // где от неё середина блока и ярко ли он светится
flat out float block;

#ifdef WORLD
in vec4 mc_Entity;
in vec4 at_tangent;
in vec4 at_midBlock;
#endif

void main() {
    gl_Position = ftransform();
    uv = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;
    light = (gl_TextureMatrix[1] * gl_MultiTexCoord1).xy;
    tint = gl_Color;
    spot = (gbufferModelViewInverse * gl_ModelViewMatrix * gl_Vertex).xyz;
    mat3 turn = mat3(gbufferModelViewInverse) * gl_NormalMatrix;
    normal = turn * gl_Normal;
#ifdef WORLD
    block = mc_Entity.x;
    across = turn * at_tangent.xyz * at_tangent.w;
    middle = vec4(at_midBlock.xyz / 64.0, at_midBlock.w / 15.0);
#else
    block = -1.0;
    across = vec3(0.0);
    middle = vec4(0.0);
#endif
}
