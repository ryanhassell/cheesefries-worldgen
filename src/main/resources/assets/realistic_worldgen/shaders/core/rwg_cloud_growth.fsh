#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>

uniform sampler2D GrowthColour;
uniform sampler2D GrowthDepth;
layout(location = 0) in vec2 uv;
layout(location = 0) out vec4 fragColor;

// Each half of the atlas holds a complete, depth-resolved surface in
// straight RGBA. Interpolate radiance and coverage, then composite once.
void main() {
    ivec2 extent = textureSize(GrowthColour, 0) / ivec2(2, 1);
    ivec2 a = clamp(ivec2(uv * vec2(extent)), ivec2(0), extent - 1);
    ivec2 b = a + ivec2(extent.x, 0);
    vec4 oldFace = texelFetch(GrowthColour, a, 0);
    vec4 newFace = texelFetch(GrowthColour, b, 0);
    float u = ColorModulator.a;
    float oldWeight = oldFace.a * (1.0 - u);
    float newWeight = newFace.a * u;
    float coverage = oldWeight + newWeight;
    if (coverage < 1.0 / 255.0) discard;
    fragColor = vec4(oldFace.rgb * oldWeight + newFace.rgb * newWeight, coverage);
    // Reversed depth already includes radial compression. Do not interpolate
    // depths through empty sky, or write a depth from an absent surface.
    gl_FragDepth = max(texelFetch(GrowthDepth, a, 0).r, texelFetch(GrowthDepth, b, 0).r);
}
