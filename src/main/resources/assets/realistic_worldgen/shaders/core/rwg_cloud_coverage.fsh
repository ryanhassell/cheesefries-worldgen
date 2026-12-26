#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D GrowthColour;
uniform sampler2D GrowthDepth;
layout(location = 0) in vec2 uv;
layout(location = 1) flat in int layer;
layout(location = 0) out vec4 fragColor;

// Identical native viewport, sampling the same pixel as the residual draw.
// The ordinary reversed depth test still clips this layer against terrain.
void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    uvec4 front = uvec4(round(texelFetch(GrowthColour, p, 0) * 255.0));
    uint code = front.a & 127u;
    if (code == 0u) discard;
    uint opacity = (front.r & 3u) + 4u * (front.g & 3u) + 16u * (front.b & 3u) + (front.a >> 7u) * 64u;
    float weight = float(code > 64u ? 128u - code : code) / 64.0 * (float(opacity) / 127.0);
    fragColor = vec4(vec3(front.rgb / 4u) * (weight / 63.0), weight);
    gl_FragDepth = texelFetch(GrowthDepth, p, 0).r;
}
