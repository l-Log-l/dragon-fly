// Повороты кватернионом.

vec3 dragonfly_turn(vec4 turn, vec3 v) {
    return v + 2.0 * cross(turn.xyz, cross(turn.xyz, v) + turn.w * v);
}

vec3 dragonfly_back(vec4 turn, vec3 v) {
    return dragonfly_turn(vec4(-turn.xyz, turn.w), v);
}
