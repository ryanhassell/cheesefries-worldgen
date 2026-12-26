#version 330
#extension GL_ARB_separate_shader_objects : require

// CLOUD-RENDERER.md CR9, from the compiled spike (checked offline with GlslCompiler and SPIRV-Cross; not yet run in game).
// Flat face colour, flat quantised haze, per-pixel dissolve (CL-9), far edge as real alpha (CLOUD-EDGE-FADE.md). Same file
// serves the opaque pipeline, the blended edge pipeline, the translucent rim pipeline (classic transparency) and the three
// OIT stages (improved transparency), exactly as vanilla clouds.fsh does with the OIT_* defines.

#include <minecraft:fog.glsl>
#ifdef RWG_CONDITIONAL
#include <minecraft:dynamictransforms.glsl>
#endif
#include <minecraft:oit.glsl>
#include <realistic_worldgen:cloud_frame.glsl>

layout(location = 0) flat in vec4 faceColor;
layout(location = 1) flat in float faceHaze;
layout(location = 2) flat in vec2 faceBand;
layout(location = 3) in vec2 horizontalOffset;
layout(location = 4) flat in vec2 edgeBand;
uniform sampler2D Sampler0;
#ifdef RWG_CONDITIONAL
uniform sampler2D CloudFront;
#endif
#ifdef RWG_MOTTLE
layout(location = 5) in vec4 noiseUv;
layout(location = 6) flat in int underside;
#endif

#ifndef OIT_ALPHA_ONLY
layout(location = 0) out vec4 fragColor;
#endif

// Periodic blue-noise ranks in GB. Bodies, rims and both halves of a swap use the same stable pixel threshold.
// The independent red channel still holds the moving underside lattice.
float pixelNoise(vec2 fragCoord) {
    vec2 rank = texelFetch(Sampler0, ivec2(fragCoord) & ivec2(255), 0).gb;
    return (dot(round(rank * 255.0), vec2(256.0, 1.0)) + 0.5) / 65536.0;
}

void main() {
    // Use real opacity for the distance fade. Clear skies use CloudDistanceFade unchanged.
    // Past the end nothing is left to show: a clip (no colour, no depth).
    float distanceXZ = length(horizontalOffset);
    float edge = cloud_edge_fade(distanceXZ, edgeBand.x);
    // Cross-fading faces still partition the pixels. Fade the contrast on those pixels
    // against the actual background as the storm recedes, including during a hand-over.
    if (edgeBand.y > 0.0 && edgeBand.x > 0.0) {
        float shoulder = 1.0 - smoothstep(0.20 * edgeBand.x, edgeBand.x, distanceXZ);
        edge = mix(edge, shoulder, edgeBand.y);
    }
    if (edge < 1.0 / 255.0) {
        discard;
    }
    // CL-9: the fade. A pixel outside the face's keep band [lo, hi) is dropped (per pixel, never per cell).
    #ifdef RWG_CONDITIONAL
    float residual = 1.0;
    #endif
    #ifndef RWG_COVERAGE
    if (faceBand.x > 0.0 || faceBand.y < 1.0) {
        #ifdef RWG_CONDITIONAL
        uvec4 packedFront = uvec4(round(texelFetch(CloudFront, ivec2(gl_FragCoord.xy), 0) * 255.0));
        uint code = packedFront.a & 127u;
        if (code != 0u) {
            // Condition on the complement of the nearest partial face. An
            // exact front can be rejected without fetching the rank texture.
            float p = float(code > 64u ? 128u - code : code) / 64.0;
            float lo = code < 64u ? p : 0.0;
            float hi = code < 64u ? 1.0 : 1.0 - p;
            float exposed = min(hi, faceBand.y) - max(lo, faceBand.x);
            if (exposed <= 0.0) discard;
            // A rising tile with no outgoing copy can expose [p,q). Integrate
            // this interval. Only unmatched partial overlaps still sample rank.
            bool rise = code < 64u && ColorModulator.r < 0.0;
            if (!rise && exposed < 1.0 - p) {
                float n = lo + pixelNoise(gl_FragCoord.xy) * (1.0 - p);
                if (n < faceBand.x || n >= faceBand.y) discard;
            }
            uint opacity = (packedFront.r & 3u) + 4u * (packedFront.g & 3u)
                    + 16u * (packedFront.b & 3u) + (packedFront.a >> 7u) * 64u;
            // The captured front supplies p*edge. Compensate exactly once so
            // distance translucency never becomes a second source of stipple.
            residual = (rise ? exposed : 1.0 - p) / (1.0 - p * (float(opacity) / 127.0));
        } else
        #endif
        {
            float n = pixelNoise(gl_FragCoord.xy);
            if (n < faceBand.x || n >= faceBand.y) discard;
        }
    }
    #endif
    vec4 color = faceColor;
    #ifdef RWG_MOTTLE
    if (underside != 0) {
        vec2 values = vec2(textureLod(Sampler0, noiseUv.xy, 0.0).r, textureLod(Sampler0, noiseUv.zw, 0.0).r);
        color.rgb = min(vec3(1.0), color.rgb * (0.88 + 0.24 * dot(values, vec2(0.66, 0.34))));
    }
    #endif
    color.rgb = mix(color.rgb, HazeColorWhite.rgb, faceHaze);

    #ifdef RWG_OPAQUE
    color.a = 1.0;                                 // MESH_OPAQUE draws lie wholly inside 0.75 of their end
    #else
    color.a *= edge;                               // MESH_EDGE bodies and the rims
    #endif

    #ifdef RWG_CONDITIONAL
    color.a *= residual;
    #endif

    #ifdef RWG_COVERAGE
    // Native RGBA8: three 6-bit colours, seven opacity bits, seven keep bits.
    // A doubly clipped retiring interval blocks farther captures but emits
    // the no-op code. Its existing rank test runs in the main pass.
    uint code = 0u;
    if (faceBand.x == 0.0 && faceBand.y < 1.0) code = uint(faceBand.y * 64.0);
    else if (faceBand.x > 0.0 && faceBand.y >= 1.0) code = 64u + uint(faceBand.x * 64.0);
    uint opacity = max(1u, uint(round(edge * 127.0)));
    uvec3 light = uvec3(round(clamp(color.rgb, 0.0, 1.0) * 63.0));
    uvec3 low = uvec3(opacity, opacity >> 2u, opacity >> 4u) & uvec3(3u);
    color = vec4(uvec4(4u * light + low, code + (opacity >> 6u) * 128u)) / 255.0;
    #endif

    #ifdef OIT_ALPHA_ONLY
    executeAlphaOnlyPhase(gl_FragCoord.z, color.a);
    #else
    #ifdef OIT_ACCUMULATE
    color = sampleColorForAccumulation(color);
    #endif
    fragColor = color;
    #endif
}
