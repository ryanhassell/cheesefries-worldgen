#version 330
#extension GL_ARB_separate_shader_objects : require

// CLOUD-RENDERER.md CR9, from the compiled spike (checked offline with GlslCompiler and SPIRV-Cross; not yet run in game).
// Cached packed-face cloud mesh for styles A and B (CLOUD-RENDERER.md 2.1, 2.2).
// One instance per face; the four corners come from the shared sequential QUADS index buffer (indices 0..3).
// Face (8 bytes, per-instance, GpuFormat.RG32_UINT, VertexFormat step rate 1):
//   x: bits 0-9 cell X, 10-19 cell Z, 20-31 cell Y (cells, tile-local, unsigned)
//   y: bits 0-2 direction (vanilla Direction 3D value: 0 down, 1 up, 2 north, 3 south, 4 west, 5 east)
//      bit 3 rim (translucent shell, style B), bits 4-7 thinness toward the light (0..15, silver lining),
//      bits 8-31 light-INDEPENDENT terms (CM-6, FaceLightTerms.java): bits 24-31 ambient coefficient, 16-23 key
//      coefficient (transmittance toward the light), 8-15 bounce coefficient (style A undersides). No camera, no day
//      time and no rain is baked: this stage multiplies the terms by the frame's colours every frame.
// Per tile, through DynamicTransforms: TextureMat is the tile model matrix (cell coordinates -> camera-relative world
// blocks: cell size for the LOD, tile origin - camera, drift, far-storm exaggeration about the cell base);
// ModelViewMat is the frame's view rotation; ColorModulator.a is the tile fade (dissolve) level,
// ColorModulator.b the draw's far-edge end in blocks.

#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>
#include <realistic_worldgen:cloud_frame.glsl>

layout(location = 0) in uvec2 Face;

layout(location = 0) flat out vec4 faceColor;
layout(location = 1) flat out float faceHaze;
layout(location = 2) flat out vec2 faceBand;
// The camera-relative horizontal position of the vertex, for the per-pixel distance fade (CloudDistanceFade.java).
layout(location = 3) out vec2 horizontalOffset;
// The end of this draw's far edge in blocks (CLOUD-EDGE-FADE.md section 4), from ColorModulator.b; 1 or less (the probe's
// (1, 1, 1, 1), a draw with no end of its own) means the frame's fade end. Y is the added storm taper weight.
layout(location = 4) flat out vec2 edgeBand;
#ifdef RWG_MOTTLE
layout(location = 5) out vec4 noiseUv;
layout(location = 6) flat out int underside;
#endif

const int packedX = 0xF03CC3;
const int packedY = 0x6666F0;
const int packedZ = 0xC3F066;

vec3 corner(int index) {
    return vec3(float((packedX >> index) & 1), float((packedY >> index) & 1), float((packedZ >> index) & 1));
}

const vec3 normals[6] = vec3[](
    vec3(0, -1, 0), vec3(0, 1, 0), vec3(0, 0, -1), vec3(0, 0, 1), vec3(-1, 0, 0), vec3(1, 0, 0)
);

void main() {
    uint x = Face.x & 1023u;
    uint z = (Face.x >> 10) & 1023u;
    uint y = Face.x >> 20;
    int direction = int(Face.y & 7u);
    bool rim = (Face.y & 8u) != 0u;
    float thin = float((Face.y >> 4) & 15u) / 15.0;
    float ambientTerm = float((Face.y >> 24) & 255u) / 255.0;
    float keyTerm = float((Face.y >> 16) & 255u) / 255.0;
    float bounceTerm = float((Face.y >> 8) & 255u) / 255.0;

    int quadVertex = gl_VertexIndex % 4;
    vec3 local = vec3(float(x), float(y), float(z)) + corner(direction * 4 + quadVertex);
    vec3 cellCentre = vec3(float(x), float(y), float(z)) + vec3(0.5);

    // Cell coordinates -> camera-relative world (TextureMat) -> view space (ModelViewMat) -> far rule -> clip.
    vec4 world = TextureMat * vec4(local, 1.0);
    vec4 worldCentre = TextureMat * vec4(cellCentre, 1.0);
    horizontalOffset = world.xz;
    edgeBand.x = ColorModulator.b > 1.0 ? ColorModulator.b : TimeStyle.w;
    // G carries -mix for outgoing and 1+mix for incoming. The 0.5 ownership split is unchanged.
    edgeBand.y = max(-ColorModulator.g, ColorModulator.g - 1.0);
    #ifdef RWG_CAPTURE
    // The offscreen pass runs before vanilla binds its cloud camera. Its
    // ModelViewMat is the frame's view-rotation-projection. Radial compression
    // commutes with the view rotation, so the depths stay in scene space.
    gl_Position = ModelViewMat * vec4(cloud_far_compress(world.xyz), 1.0);
    #else
    vec4 viewPos = ModelViewMat * world;
    gl_Position = ProjMat * vec4(cloud_far_compress(viewPos.xyz), 1.0);

    #endif

    // CM-6: the colour is composed here, every frame, from the baked coefficients and the frame uniform, so a rebuild after
    // the camera moved or the sun moved changes no kept face's bytes. Mirrors FaceLightTerms.lit (the constants too):
    //   ambient colour by face class * ambient + key colour * key * max(0, slope * n.L + offset) + bounce colour * bounce
    //   + the silver lining. Style A: 0.62 * (n.L + 0.4) / 1.4 and a continuous lobe; style B (id 1): 0.4 + 0.6 n.L and a
    //   lobe quantised to 4 hard steps.
    bool styleB = TimeStyle.y > 0.5 && TimeStyle.y < 1.5;
    #ifdef RWG_MOTTLE
    // Absolute cell origin before drift and camera translation, shared across tile edges.
    vec2 cloud = (ModelOffset.xz + local.xz) * TextureMat[0].x;
    noiseUv = (cloud.xyxy / vec4(24.0, 24.0, 7.0, 7.0) + 0.5) / 256.0;
    underside = direction == 0 && !styleB ? 1 : 0;
    #endif
    vec3 ambientColour = direction == 1 ? AmbientTop.rgb : (direction == 0 ? AmbientBottom.rgb : AmbientSide.rgb);
    float slope = styleB ? 0.6 : 0.442857142857;
    float offset = styleB ? 0.4 : 0.177142857143;
    float diffuse = max(dot(normals[direction], LightDirFlash.xyz) * slope + offset, 0.0);
    vec3 toCell = normalize(worldCentre.xyz);
    float c = max(dot(toCell, LightDirFlash.xyz), 0.0);
    float rimLight = styleB
            ? floor(thin * pow(c, 14.0) * 4.0 + 0.5) / 4.0 * LightColorRim.a
            : keyTerm * (1.15 * pow(c, 24.0) + 0.18 * pow(c, 3.0)) * LightColorRim.a;
    vec3 lit = ambientColour * ambientTerm + LightColorRim.rgb * (keyTerm * diffuse + rimLight)
            + BounceColor.rgb * bounceTerm + vec3(LightDirFlash.w * 0.6);

    // CL-9: a fading draw is a per-PIXEL dither, never a per-cell one (a cell is a block or more across, so a per-cell keep
    // rule shows as large squares appearing and disappearing). The vertex stage only passes the keep band; the fragment
    // stage keeps a pixel when its screen-space noise n (a fixed pattern, stable over time) satisfies lo <= n < hi.
    //   plain draw (ColorModulator.g >= 0.5): the band is [0, a), the whole range at a == 1 (a noise of exactly 1.0 cannot occur);
    //   the outgoing version of a cross-fade (ColorModulator.g <= 0): [a, r), so a face in both versions is drawn once per pixel.
    // Which faces fade at all is decided on the CPU in world cells (CL-8, CL-16: the kept faces of a hand-over are not in the
    // fading group), so only a face one version has ever dithers.
    faceBand = ColorModulator.g < 0.5
            ? vec2(ColorModulator.a, ColorModulator.r >= 1.0 ? 2.0 : ColorModulator.r)
            : vec2(0.0, ColorModulator.a >= 1.0 ? 2.0 : ColorModulator.a);
    float alpha = rim ? 0.62 : 1.0;
    // Match FaceLightTerms.lit. Only the dry daylight palette lifts the
    // underside relative to the top. Preserve the flash and the shaded base.
    vec3 colour = min(lit, vec3(1.0));
    float lift = clamp((AmbientBottom.r - AmbientTop.r) / 0.18, 0.0, 1.0);
    if (!styleB && direction != 0 && lift > 0.0 && LightDirFlash.w == 0.0) {
        vec3 side = direction == 1 ? lit : lit * vec3(0.94, 0.97, 1.0);
        vec3 excess = max(vec3(0.0), side - 0.76);
        vec3 soft = min(vec3(0.76), side) + 0.24 * excess / (0.24 + excess);
        colour = mix(colour, soft, lift);
    }
    faceColor = vec4(colour, alpha);
    faceHaze = cloud_haze(worldCentre.xyz, length(worldCentre.xyz));
}
