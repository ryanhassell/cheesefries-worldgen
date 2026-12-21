#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>

uniform sampler2D GrowthColour;
uniform sampler2D GrowthDepth;
layout(location = 0) in vec2 uv;
layout(location = 1) flat in int layer;
layout(location = 0) out vec4 fragColor;

// Each half of the atlas holds a complete, depth-resolved surface in
// straight RGBA. Interpolate radiance and coverage, then composite once.
void main() {
    ivec2 extent = textureSize(GrowthColour, 0) / ivec2(2, 1);
    ivec2 a = clamp(ivec2(uv * vec2(extent)), ivec2(0), extent - 1);
    ivec2 b = a + ivec2(extent.x, 0);
    float oldDepth = texelFetch(GrowthDepth, a, 0).r;
    float newDepth = texelFetch(GrowthDepth, b, 0).r;
    bool split = layer != 0 && oldDepth != newDepth && min(oldDepth, newDepth) > 0.0;
    if (layer == 1 && !split) discard;
    vec4 oldFace = texelFetch(GrowthColour, a, 0);
    vec4 newFace = texelFetch(GrowthColour, b, 0);
    float u = ColorModulator.a;
    float oldWeight = oldFace.a * (1.0 - u);
    float newWeight = newFace.a * u;
    if (split) {
        // Larger depth is nearer. Test each sample separately, so terrain
        // between them never receives the farther surface colour. The near
        // fragment attenuates the back layer by (1 - front), so compensate
        // exactly once to preserve the original unobstructed mixture.
        bool oldNear = oldDepth > newDepth;
        float front = oldNear ? oldWeight : newWeight;
        bool back = layer == 1;
        bool useOld = oldNear != back;
        float weight = useOld ? oldWeight : newWeight;
        if (weight <= 0.0) discard;
        if (back) weight = min(1.0, weight / max(1.0 - front, 1e-6));
        fragColor = vec4((useOld ? oldFace.rgb : newFace.rgb) * weight, weight);
        gl_FragDepth = useOld ? oldDepth : newDepth;
        return;
    }
    float coverage = oldWeight + newWeight;
    if (coverage < 1.0 / 255.0) discard;
    fragColor = vec4(oldFace.rgb * oldWeight + newFace.rgb * newWeight, coverage);
    // Reversed depth already includes radial compression. Do not interpolate
    // depths through empty sky, or write a depth from an absent surface.
    gl_FragDepth = max(oldDepth, newDepth);
}
