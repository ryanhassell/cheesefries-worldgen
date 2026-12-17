#version 330
#extension GL_ARB_separate_shader_objects : require

// TL-r3: the funnel's solid layers write depth, so the cloud pass (drawn later, depth tested against the main depth) cannot paint the
// deck behind the funnel over it. A depth write has no partial value, so the soft fringe (alpha under the cutoff) is dropped here and
// the haze layers (dust, wisps, puffs, rain) keep the blended no-depth shader.

#include <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;

layout(location = 0) in vec4 vertexColor;
layout(location = 1) in vec2 texCoord0;

layout(location = 0) out vec4 fragColor;

void main() {
    vec4 color = texture(Sampler0, texCoord0) * vertexColor * ColorModulator;
    if (color.a < 0.35) {
        discard;
    }
    fragColor = color;
}
