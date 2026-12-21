#version 330
#extension GL_ARB_separate_shader_objects : require
#include <minecraft:dynamictransforms.glsl>

layout(location = 0) out vec2 uv;

// Only shade pixels inside the projected storm window. The same inverse
// projection maps both surfaces to the main pass without changing its viewport.
const vec2 corners[6] = vec2[](vec2(0,0), vec2(1,0), vec2(1,1), vec2(0,0), vec2(1,1), vec2(0,1));
void main() {
    uv = corners[gl_VertexIndex];
    gl_Position = TextureMat * vec4(uv * 2.0 - 1.0, 0.0, 1.0);
}
