#version 330
#extension GL_ARB_separate_shader_objects : require

// CLOUD-RENDERER.md CR9, from the compiled spike (checked offline with GlslCompiler and SPIRV-Cross; not yet run in game).
// Style C composite, drawn inside vanilla's cloud slot of the main render pass (the
// CloudRenderer.render hook). Nearest-neighbour upsample of the half-resolution march (pixel art), written with
// gl_FragDepth at the first opaque hit after the far-plane rule, and depth-tested (GREATER_THAN_OR_EQUAL, reversed Z)
// against the scene, so terrain, water and later weather sort against the clouds.

#include <minecraft:projection.glsl>
#include <minecraft:dynamictransforms.glsl>
#include <realistic_worldgen:cloud_frame.glsl>

layout(std140) uniform CloudMarch {
    mat4 InvViewProj;
    vec4 CameraPos;
    vec4 FieldOrigin;
    vec4 DriftAndTier;
};

uniform sampler2D CloudColorSampler;   // RGBA16F premultiplied, half resolution
uniform sampler2D CloudHitSampler;     // R32F first-hit distance in blocks, half resolution

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

void main() {
    vec4 cloud = texture(CloudColorSampler, texCoord);
    // CR18: a pixel with no cloud may still carry the air light (added light, no coverage): keep it unless it is black.
    if (cloud.a < 0.01 && max(cloud.r, max(cloud.g, cloud.b)) < 0.002) {
        discard;
    }
    float hit = texture(CloudHitSampler, texCoord).r;

    vec4 farWorld = InvViewProj * vec4(texCoord * 2.0 - 1.0, 0.0, 1.0);
    vec3 dir = normalize(farWorld.xyz / farWorld.w);
    float distance = hit > 0.0 ? hit : FarParams.y;   // a see-through-only pixel sorts at the far limit
    vec4 view = ModelViewMat * vec4(dir * distance, 1.0);
    vec4 clip = ProjMat * vec4(cloud_far_compress(view.xyz), 1.0);
    float ndcDepth = clip.z / clip.w;
    #ifdef RENDERPEARL_DEPTH_IS_ZERO_TO_ONE
    gl_FragDepth = ndcDepth;
    #else
    gl_FragDepth = ndcDepth * 0.5 + 0.5;
    #endif

    fragColor = cloud;   // premultiplied; pipeline blend is TRANSLUCENT_PREMULTIPLIED_ALPHA
}
