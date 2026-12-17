#ifndef REALISTIC_WORLDGEN_CLOUD_FRAME_GLSL
#define REALISTIC_WORLDGEN_CLOUD_FRAME_GLSL

// CLOUD-RENDERER.md CR9, from the compiled spike (checked offline with GlslCompiler and SPIRV-Cross; not yet run in game).
// One std140 block per frame, written by CloudFrameUniform.write. Byte offsets are fixed:
// every member is a vec4, so std140 adds no padding (10 x 16 = 160 bytes).
layout(std140) uniform CloudFrame {
    vec4 LightDirFlash;   // xyz: unit vector toward the key light (sun, or moon at night); w: lightning flash 0..1
    vec4 LightColorRim;   // rgb: key-light colour; a: rim (silver-lining) gain
    vec4 HazeColorWhite;  // rgb: this frame's final fog colour (WeatherFogMixin capture); a: whiteout weight 0..1
    vec4 HazeParams;      // x: 1 / visibility length L (blocks); y: haze scale height H; z: camera Y; w: ground Y reference
    vec4 FarParams;       // x: compression start a; y: compression limit b; z: depthFar; w: 1 / haze quantisation steps
    vec4 TimeStyle;       // x: seconds; y: style id (0 A, 1 B, 2 C); z: light bands; w: distance fade end in blocks (0: no fade)
    vec4 AmbientTop;      // CM-6: rgb ambient colour of an up face (scaled by the face's ambient byte)
    vec4 AmbientSide;     // rgb ambient colour of a side face
    vec4 AmbientBottom;   // rgb ambient colour of a down face
    vec4 BounceColor;     // rgb underside bounce colour (style A; 0 for B)
};

// The cloud edge law (CloudDistanceFade.opacity, CLOUD-EDGE-FADE.md section 4): opacity 1 out to 0.75 of the end, 0 at the
// end, smoothstep between, by HORIZONTAL distance from the camera (blocks). The end is the draw's own (styles A and B: the
// smaller of the part's range and the render-distance end) or the frame's; 0 or less means no fade.
float cloud_edge_fade(float horizontalDistance, float end) {
    if (!(end > 0.0)) {
        return 1.0;
    }
    float s = clamp((horizontalDistance - 0.75 * end) / (0.25 * end), 0.0, 1.0);
    return 1.0 - s * s * (3.0 - 2.0 * s);
}

// The same law at the frame's end (TimeStyle.w is max(8, 2 x render distance) chunks x 16; 0 means off). Style C uses it.
float cloud_distance_fade(float horizontalDistance) {
    return cloud_edge_fade(horizontalDistance, TimeStyle.w);
}

// The full-eye-distance far-plane rule (CLOUD-RENDERER.md 1.6). Radial and monotone: a view-space point keeps its
// direction (so its screen position is exact), its distance d maps to a + (b - a)(d - a)/((d - a) + (b - a)) past a,
// which never reaches b < depthFar, and depth order is kept.
vec3 cloud_far_compress(vec3 viewPos) {
    float d = length(viewPos);
    float a = FarParams.x;
    if (d <= a) {
        return viewPos;
    }
    float span = FarParams.y - a;
    float t = d - a;
    float dd = a + span * t / (t + span);
    return viewPos * (dd / d);
}

// Aerial haze toward the frame fog colour with density exp(-(y - ground)/H), integrated along the sight line
// (closed form for a straight ray), quantised to hard steps so a face never carries a gradient.
float cloud_haze(vec3 worldOffset, float distance) {
    float H = max(HazeParams.y, 1.0);
    float y0 = HazeParams.z - HazeParams.w;
    float y1 = y0 + worldOffset.y;
    float dy = y1 - y0;
    float rho0 = exp(-max(y0, 0.0) / H);
    float meanRho = abs(dy) < 1.0 ? rho0 : H * (exp(-max(y0, 0.0) / H) - exp(-max(y1, 0.0) / H)) / dy;
    float haze = 1.0 - exp(-distance * meanRho * HazeParams.x);
    haze = max(haze, HazeColorWhite.a);
    float steps = 1.0 / max(FarParams.w, 1e-3);
    return floor(haze * steps + 0.5) / steps;
}

#endif
