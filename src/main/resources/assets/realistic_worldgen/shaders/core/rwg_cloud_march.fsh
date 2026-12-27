#version 330
#extension GL_ARB_separate_shader_objects : require

// CLOUD-RENDERER.md CR17: style C march, a port of the reference SoftCloudField and SoftCloudRenderer, function for
// function with the Java mirror SoftMarchReference. The shader computes in 32-bit floats where the mirror uses doubles,
// and keeps 24 bits of each lattice hash.
//
// Two builds of this file, one mode each (CloudPipelines). MARCH is the game's. MARCH_REFERENCE defines
// RWG_REFERENCE_MARCH and is the probe's: the reference's own noise and deck body, no per-object tiers and no jumps.
//
// Keep it small. A driver expands every function at every call, so a second call to a heavy function doubles it and all it
// calls. With eight copies of the light rays this file took over three minutes to compile on an RTX 3080 and froze the game
// at world join. shade, tau_along, view_density, storm_gap and cap_fill have one call each for that reason; tiered keeps two
// calls to part_at because it draws at half the speed without them. CloudMarchShaderTests fails if the shader grows again.
//
// Runs in CloudRenderer.prepare (no render pass open) into an RGBA16F colour target (encoded colour, premultiplied by
// its opacity through the blend) and an R32F target holding the first opaque-hit distance in blocks (0 = none).
// Vertex stage is vanilla minecraft:core/screentriangle. GLSL 330: texelFetch and textureLod, no textureGather, no bitfieldExtract,
// no 64-bit integers (the reference's 64-bit hash runs on uvec2(lo, hi) with 16-bit-half products).
//
// Inputs (one set per 20 ticks, packed by SoftFieldPack, SoftCloudRecords and SoftStormPack):
//   CloudLayerMap  Live: two 512 x 256 pages stacked vertically, RGBA16F base/top/cover/deck presence, clear = all zero.
//                  Probe: single page, alpha holds type. Both use low x 0..255 and mid x 256..511.
//   CloudRecords   (side * 12) x side RGBA32F: one cumulus record per grid cell (SoftCloudRecords): t0 (cx, cz relative
//                  to RecordGrid.xy, radius, height), t1 (base, layer top, bound, puff count), t2 the 64-bit seed as
//                  four 16-bit chunks, t3..t11 the puffs 1..9 as (px, pz, pr, top); radius 0 is an empty cell.
//   CloudBubbles   128 x 16 RGBA32F: row = storm slot; texels 1 + 2k and 2 + 2k are bubble k as (x, y, z, radius)
//                  and (halfHeight, 0, 0, 0), in the storm's apparent space; radius 0 ends the list.
//   CloudStorms    43 x 16 RGBA32F: row = storm slot (SoftStormPack): t0 (cx, cz, baseY, exag), t1 (topY, anvilBase,
//                  anvilTop, overshoot), t2 (reach, towerR, hs, flank count), t3 (ax, az, mx, mz), t4 + 12k flank k,
//                  t40 (shaft x, z, radius, intensity), t41 (shaft ground Y, core top Y, hidden steps, noise seed),
//                  t42 (tower tier, anvil tier, wall drop, wall radius). If drop > 0, t3.zw is the offset to the tornado.
//   CloudNoise     1024 x 512 R8 tiling noise atlas: the game's noise. The reference build has its own value noise and
//                  reads this one only when GlowColour.a is 1.
//
// CR18 game mode (the MARCH build; the reference build is CR17's march exactly): every noise
// relative to its own object (record centre and base, storm centre and base with the storm's own seed), deck noise
// periodic on DECK_PERIOD blocks at the point plus DriftAndTier.xy, stepped per-object opacity (records: the fraction
// of the puff count; storms: t41.z), the deck window's smooth edge fade, DriftAndTier.w as a global density scale, storms evaluated only inside the ray's
// storm envelope, flagged empty record cells skipped, and the effects of CameraLocal.w: bit 1 rain shafts under storms
// (the reference's rain voxels), bit 2 the crepuscular air light (the reference's, 12 samples). Fix round 1: every
// record and storm part drawn on its own voxel tier (t1.y of a record, t42 of a storm; view_density, sub_alpha) with the
// stepped hand-over, the walk at the storm tier inside storm parts (walk_width), sphere tracing inside the storm envelope
// (storm_skip), the cumulus band widened by the tier map (Tiers), and a ray capped in a deck finished with it (cap_fill).
// SoftMarchReference mirrors all of it.

#include <realistic_worldgen:cloud_frame.glsl>

layout(std140) uniform CloudMarch {
    mat4 InvViewProj;     // clip -> camera-relative far point (blocks), column-major
    vec4 CameraPos;       // xyz camera world position; w: march step cap
    vec4 FieldOrigin;     // xy: world XZ of layer-map texel (0, 0); z: blocks per texel; w: texels across (256)
    vec4 DriftAndTier;    // xy: reference mode the cumulus noise offset; game mode the deck noise shift (the camera
                          // frame offset minus the mid drift, wrapped on DECK_PERIOD, plus one period: always in
                          // [DECK_PERIOD, 2 DECK_PERIOD)); z: not read here, the build sets the mode; w: game mode density scale
};

layout(std140) uniform CloudMarchField {
    vec4 RecordGrid;      // xy: world XZ of record cell (0, 0), cloud-space aligned (see CloudMarchFieldUniform); z: cell size; w: cells per side
    vec4 Slab;            // x: lowest Y a ray marches from; y: field yMin; z: field yMax; w: ground shade 0..1
    vec4 SkyZenith;       // rgb: zenith sky colour (linear); a: 1 when the key light is the sun, 0 for the moon
    vec4 SkyHorizon;      // rgb: horizon sky colour (linear); a: sunrise and sunset glow weight
    vec4 GlowColour;      // rgb: glow colour (linear); a: reference build only, 0 its value noise, 1 the atlas
    vec4 DeckSeedLow;     // the low deck slab's 64-bit seed as four 16-bit chunks, low first
    vec4 DeckSeedMid;     // the mid deck slab's seed
    vec4 AnchorPos;       // xyz: the voxel walk's anchor, in CameraPos's frame: multiples of 128 (X, Z) and 64 (Y);
                          // w: game mode, the widest voxel for which a near-flagged empty record cell may be skipped
    vec4 CameraLocal;     // xyz: the camera relative to the anchor (CameraPos.xyz - AnchorPos.xyz, exact on the CPU);
                          // w: game mode effects, bit 1 rain shafts, bit 2 air light
    vec4 Bands;           // game mode: x, y the cumulus' lowest base and highest top; z, w the decks' lowest and highest
                          // density (base - 40, top + 12); band_skip widens them per voxel, light rays do not; x > y is empty
    vec4 Tiers;           // game mode (CR18 fix round 1): x the cumulus tier map, for each walk width 4..128 (3 bits each,
                          // lowest first) the widest record tier it can meet; y, z for each walk width (8 bits each, three
                          // per value) the ray distance in walk voxels from which it can (255: never); w storm rows + 1, 0 for probes
    vec4 DeckPull;        // xy offset into older page (texels), z new weight, w new page + 1 (0 for probes)
};

uniform sampler2D CloudLayerMap;
uniform sampler2D CloudRecords;
uniform sampler2D CloudBubbles;
uniform sampler2D CloudStorms;
uniform sampler2D CloudNoise;

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 outColor;
layout(location = 1) out vec4 outHit;

const float MAX_DIST = 30000.0;
const float LIGHT_T_MAX = 6000.0;
const int MARCH_LOOP_LIMIT = 4096;
const float SIGMA_VIEW = 0.80;
const float SIGMA_LIGHT = 0.11;
const vec3 GROUND_ALBEDO = vec3(0.16, 0.19, 0.12);
const int RECORD_TEXELS = 12;
const int STORM_SLOTS = 16;

int storm_slots() {
    return Tiers.w > 0.0 ? int(Tiers.w) - 1 : STORM_SLOTS;
}
const int STORM_FLANK_TEXEL = 4;
const int STORM_FLANKS = 3;
const int BUBBLES_PER_STORM = 63;
const float TAU = 6.283185307179586;
const int STORM_SHAFT_TEXEL = 40;
const int STORM_TIER_TEXEL = 42;
const float RAIN_SIGMA = 0.004;
const vec3 RAIN_COLOUR = vec3(0.262251, 0.313989, 0.391572);
const int AIR_SAMPLES = 12;
const float AIR_RANGE = 14000.0;
const float AIR_FOOTPRINT = 48.0;
const int AIR_LIGHT_STEPS = 6;
const float STORM_ENVELOPE_MARGIN = 256.0;
const float WINDOW_FADE_FRACTION = 0.15;
const float DECK_PERIOD = 63000.0;
const int CAP_FILL_PROBES = 64;

// What the walk stopped at, and the voxel to shade: centre, width, density and the face the ray entered through.
const int NOTHING = 0;
const int CLOUD = 1;
const int RAIN = 2;
const int CAPPED_DECK = 3;

struct Voxel {
    vec3 centre;
    float width;
    float rho;
    int axis;
    float face;
};

#ifdef RWG_REFERENCE_MARCH
const bool GAME = false;
#else
const bool GAME = true;
#endif

bool game_mode() {
    return GAME;
}

bool effect_on(int bit) {
    return game_mode() && (int(CameraLocal.w + 0.5) & bit) != 0;
}

// ------------------------------------------------------------------------- 64-bit integers as uvec2(lo, hi) ---

// A 64-bit value plus an unsigned 32-bit one.
uvec2 add64(uvec2 a, uint b) {
    uint lo = a.x + b;
    return uvec2(lo, a.y + (lo < a.x ? 1u : 0u));
}

// A 64-bit seed from its four 16-bit chunks (SoftNoise64.chunks16).
uvec2 seed_of(vec4 c) {
    return uvec2(uint(c.x) | (uint(c.y) << 16u), uint(c.z) | (uint(c.w) << 16u));
}

// ----------------------------------------------------------------------------------------------- noise ---

#ifdef RWG_REFERENCE_MARCH
float fade(float t) {
    return t * t * t * (t * (t * 6.0 - 15.0) + 10.0);
}

// The full 64-bit product of two unsigned 32-bit values, through 16-bit halves (SoftNoise64.mul32x32).
uvec2 mul32x32(uint a, uint b) {
    uint a0 = a & 0xFFFFu;
    uint a1 = a >> 16u;
    uint b0 = b & 0xFFFFu;
    uint b1 = b >> 16u;
    uint p00 = a0 * b0;
    uint p01 = a0 * b1;
    uint p10 = a1 * b0;
    uint p11 = a1 * b1;
    uint mid = (p00 >> 16u) + (p01 & 0xFFFFu) + (p10 & 0xFFFFu);
    return uvec2((mid << 16u) | (p00 & 0xFFFFu), p11 + (p01 >> 16u) + (p10 >> 16u) + (mid >> 16u));
}

// A sign-extended int times an unsigned 32-bit constant, as 64 bits (SoftNoise64.mulSigned).
uvec2 mul_signed(int x, uint c) {
    uvec2 p = mul32x32(uint(x), c);
    if (x < 0) {
        p.y -= c;
    }
    return p;
}

// 64 by 64 bits, the low 64 bits of the product (SoftNoise64.mul64).
uvec2 mul64(uvec2 a, uvec2 b) {
    uvec2 p = mul32x32(a.x, b.x);
    p.y += a.x * b.y + a.y * b.x;
    return p;
}

// The reference's Noise3.lattice, keeping the top 24 bits (SoftNoise64.latticeTop24ViaU32).
float lattice(uvec2 seed, ivec3 p) {
    uvec2 h = seed ^ mul_signed(p.x, 0x8DA6B343u) ^ mul_signed(p.y, 0xD8163841u) ^ mul_signed(p.z, 0xCB1AB31Fu);
    h = mul64(h, uvec2(0x7F4A7C15u, 0x9E3779B9u));
    h ^= uvec2((h.x >> 29u) | (h.y << 3u), h.y >> 29u);
    h = mul64(h, uvec2(0x1CE4E5B9u, 0xBF58476Du));
    h.x ^= h.y;
    return float(h.y >> 8u) * (1.0 / 16777216.0);
}

// The reference's Noise3.value: trilinear value noise with the quintic fade.
float value_noise(uvec2 seed, vec3 p) {
    vec3 i = floor(p);
    ivec3 q = ivec3(i);
    float fx = fade(p.x - i.x);
    float fy = fade(p.y - i.y);
    float fz = fade(p.z - i.z);
    float c000 = lattice(seed, q);
    float c100 = lattice(seed, q + ivec3(1, 0, 0));
    float c010 = lattice(seed, q + ivec3(0, 1, 0));
    float c110 = lattice(seed, q + ivec3(1, 1, 0));
    float c001 = lattice(seed, q + ivec3(0, 0, 1));
    float c101 = lattice(seed, q + ivec3(1, 0, 1));
    float c011 = lattice(seed, q + ivec3(0, 1, 1));
    float c111 = lattice(seed, q + ivec3(1, 1, 1));
    float x00 = c000 + (c100 - c000) * fx;
    float x10 = c010 + (c110 - c010) * fx;
    float x01 = c001 + (c101 - c001) * fx;
    float x11 = c011 + (c111 - c011) * fx;
    float y0 = x00 + (x10 - x00) * fy;
    float y1 = x01 + (x11 - x01) * fy;
    return y0 + (y1 - y0) * fz;
}
#endif

// The atlas: nearest texel of the 128-unit period, as SoftNoiseAtlas.noise3.
float atlas_noise3(vec3 p) {
    vec3 q = fract(p / 128.0) * vec3(128.0, 32.0, 128.0);
    int slice = clamp(int(floor(q.y)), 0, 31);
    int tx = clamp(int(floor(q.x)), 0, 127);
    int tz = clamp(int(floor(q.z)), 0, 127);
    ivec2 texel = ivec2((slice % 8) * 128 + tx, (slice / 8) * 128 + tz);
    return texelFetch(CloudNoise, texel, 0).r;
}

// One noise sample (SoftMarchReference.noise).
float noise(uvec2 seed, vec3 p) {
#ifdef RWG_REFERENCE_MARCH
    if (!(GlowColour.a >= 0.5)) {
        return value_noise(seed, p);
    }
#endif
    vec3 off = vec3(float(seed.x & 0xFFFFu), float(seed.x >> 16u), float(seed.y & 0xFFFFu)) * (128.0 / 65536.0);
    return atlas_noise3(p + off);
}

// The reference's Noise3.billow, three octaves; an octave whose prefilter weight is 0 is not sampled.
float billow(uvec2 seed, vec3 p, float minWave) {
    float sum = 0.0;
    float amp = 0.5;
    float norm = 0.0;
    float wave = 1.0;
    for (int o = 0; o < 3; o++) {
        float k = clamp((wave - minWave) / max(1e-9, minWave), 0.0, 1.0);
        float n = k > 0.0 ? 1.0 - abs(2.0 * noise(add64(seed, uint(o) * 0x2F2F2Fu), p) - 1.0) : 0.0;
        sum += amp * k * n + amp * (1.0 - k) * 0.62;
        norm += amp;
        p = p * 2.07 + vec3(11.3, 5.1, 7.7);
        amp *= 0.5;
        wave *= 0.483;
    }
    return sum / norm;
}

// The reference's Noise3.fbm3.
float fbm3(uvec2 seed, vec3 p, int octaves) {
    float sum = 0.0;
    float amp = 0.5;
    float norm = 0.0;
    for (int o = 0; o < 3; o++) {
        if (o >= octaves) {
            break;
        }
        sum += amp * noise(add64(seed, uint(o) * 0x1F1F1Fu), p);
        norm += amp;
        p = p * 2.03 + vec3(17.1, 3.7, 9.3);
        amp *= 0.5;
    }
    return sum / norm;
}

float fbm2(uvec2 seed, vec2 xz, int octaves) {
    return fbm3(seed, vec3(xz.x, 0.5, xz.y), octaves);
}

// ------------------------------------------------------------------------------------------ field reads ---

// Fade the covered share continuously. Applying this to quantized voxel shape makes the last column pop.
float window_fade(vec2 t) {
    float e = max(abs(t.x - 128.0), abs(t.y - 128.0)) / 128.0;
    return smoothstep(0.0, WINDOW_FADE_FRACTION, 1.0 - e);
}

void deck_page(vec2 t, float page, out vec4 low, out vec4 mid) {
    // Clamp each half and page independently. An atlas edge must never sample the neighbouring layer.
    vec2 uv = (clamp(t, vec2(0.5), vec2(255.5)) + vec2(0.0, 256.0 * page)) / 512.0;
    low = textureLod(CloudLayerMap, uv, 0.0);
    mid = textureLod(CloudLayerMap, uv + vec2(0.5, 0.0), 0.0);
}

vec4 normalize_deck(vec4 slab) {
    if (!(slab.a > 0.0) || !(slab.b > 0.0)) return vec4(0.0);
    return vec4(slab.rg / slab.a, slab.b, 2.0);
}

void layer_slabs(vec2 xz, out vec4 low, out vec4 mid, out float edge) {
    vec2 t = (xz - FieldOrigin.xy) / FieldOrigin.z;
    if (t.x < 0.0 || t.y < 0.0 || t.x >= 256.0 || t.y >= 256.0) {
        low = vec4(0.0);
        mid = vec4(0.0);
        edge = 0.0;
        return;
    }
    if (DeckPull.w > 0.0) {
        float page = DeckPull.w - 1.0;
        deck_page(t, page, low, mid);
        vec2 oldT = t + DeckPull.xy;
        if (DeckPull.z < 1.0 && all(greaterThanEqual(oldT, vec2(0.0))) && all(lessThan(oldT, vec2(256.0)))) {
            vec4 oldLow, oldMid;
            deck_page(oldT, 1.0 - page, oldLow, oldMid);
            low = mix(oldLow, low, DeckPull.z);
            mid = mix(oldMid, mid, DeckPull.z);
        }
        low = normalize_deck(low);
        mid = normalize_deck(mid);
    } else {
        low = texelFetch(CloudLayerMap, ivec2(t), 0);
        mid = texelFetch(CloudLayerMap, ivec2(256 + int(t.x), int(t.y)), 0);
    }
    edge = game_mode() ? window_fade(t) : 1.0;
}

// Texel t of a cloud record whose texel 0 is at 'at': in CloudRecords (src 0) or a storm's flank in CloudStorms (src 1).
vec4 record_texel(int src, ivec2 at, int t) {
    if (src == 0) {
        return texelFetch(CloudRecords, at + ivec2(t, 0), 0);
    }
    return texelFetch(CloudStorms, at + ivec2(t, 0), 0);
}

// ------------------------------------------------------------------------------------------- density ---

// The reference's puffDensity of one record: puffs, cauliflower billow, base, footprint prefilter. The record's
// centre is relative to 'origin'; the noise is sampled at the point minus 'noiseOffset'.
float puff_density(int src, ivec2 at, vec2 origin, vec2 noiseOffset, vec3 p, float v) {
    vec4 head = record_texel(src, at, 0);
    vec4 layer = record_texel(src, at, 1);
    float radius = head.z;
    float height = head.w;
    float base = layer.x;
    // CR18: the record's stepped opacity, in the fraction of its puff count (SoftCloudRecords.fadeOf); 1 for CR17's.
    float fade = max(0.0, 1.0 - fract(layer.w) * (4.0 / 3.0));
    if (!(fade > 0.0)) {
        return 0.0;
    }
    if (p.y < base || p.y > layer.y + 2.0) {
        return 0.0;
    }
    if (p.y > base + height + v) {
        return 0.0;
    }
    vec2 d = p.xz - (origin + head.xy);
    float reach = layer.z + v;
    if (dot(d, d) > reach * reach) {
        return 0.0;
    }
    int n = int(layer.w);
    float s = -1e9;
    for (int j = 0; j < 10; j++) {
        if (j >= n) {
            break;
        }
        vec4 puff = j == 0 ? vec4(0.0, 0.0, 0.66 * radius, 0.80 * height) : record_texel(src, at, 2 + j);
        float lift = j == 0 ? 0.30 : (j <= 2 ? 0.55 : 0.28);
        float pyc = base + puff.w * lift;
        float ph = puff.w * (1.0 - lift);
        vec2 e = d - puff.xy;
        float ey = (p.y - pyc) / ph;
        float q = 1.0 - ((e.x * e.x + e.y * e.y) / (puff.z * puff.z) + ey * ey);
        s = max(s, q);
    }
    float hf = (p.y - base) / height;
    float w = 0.30 + 0.70 * min(1.0, hf * 1.8);
    // billow() is 0..1, so it moves s by -0.725 w to 0.525 w. Read it only where that decides something.
    if (s <= -0.53 * w) {
        return 0.0;
    }
    float soft = 0.16 + 1.2 * v / radius;
    float spread = v > radius ? min(1.0, 1.6 * radius * radius / (v * v)) : 1.0;
    bool rounded = src == 0 && game_mode() && hf < 0.14;
    if (!rounded && s - 0.73 * w >= soft) {
        return spread * fade;
    }
    uvec2 seed = seed_of(record_texel(src, at, 2));
    float lambda = 0.36 * radius;
    vec3 np = game_mode()
            ? vec3(d.x / lambda, (p.y - base) / (0.85 * lambda), d.y / lambda)
            : vec3((p.x - noiseOffset.x) / lambda, p.y / (0.85 * lambda), (p.z - noiseOffset.y) / lambda);
    float b = billow(seed, np, 1.5 * v / lambda);
    s += 1.25 * (b - 0.58) * w;
    float rho = clamp(s / soft, 0.0, 1.0);
    // Round the lower edges of live fair cumulus inward. The puff field already
    // describes each lobe's rim, and the existing billow breaks up the low shelf.
    if (rounded) {
        float roll = min(12.0, min(0.14 * height, 0.12 * radius));
        float rim = clamp(1.0 - 1.25 * s, 0.0, 1.0);
        float lip = 0.60 * rim * rim + 0.12 * clamp(1.0 - b, 0.0, 1.0);
        rho *= smoothstep(lip, lip + 0.28, (p.y - base) / roll);
    }
    return rho * spread * fade;
}

// The 3 by 3 record cells around the point (the reference's cumulusDensity).
float cumulus_density(vec3 p, float v) {
    ivec2 c0 = ivec2(floor((p.xz - RecordGrid.xy) / RecordGrid.z));
    int side = int(RecordGrid.w);
    float best = 0.0;
    for (int iz = max(c0.y - 1, 0); iz <= min(c0.y + 1, side - 1); iz++) {
        for (int ix = max(c0.x - 1, 0); ix <= min(c0.x + 1, side - 1); ix++) {
            ivec2 at = ivec2(ix * RECORD_TEXELS, iz);
            if (!(texelFetch(CloudRecords, at, 0).z > 0.0)) {
                continue;
            }
            best = max(best, puff_density(0, at, RecordGrid.xy, DriftAndTier.xy, p, v));
        }
    }
    return best;
}

// CR18: c modulo period in [0, period), exact for a whole c (SoftMarchReference.wrapCell).
float wrap_cell(float c, float period) {
    float w = c - period * floor((c + 0.5) / period);
    return w < 0.0 ? w + period : w;
}

// CR18: value noise with its X and Z lattice wrapped every 'period' cells (SoftMarchReference.wrappedNoise).
float wrapped_noise(uvec2 seed, vec3 p, float period) {
    return noise(seed, vec3(wrap_cell(p.x, period), p.y, wrap_cell(p.z, period)));
}

// CR18: the game deck's fbm, lacunarity exactly 2, X and Z repeating every 'period' units (SoftMarchReference.deckFbm).
float deck_fbm(uvec2 seed, vec3 p, int octaves, float period) {
    float sum = 0.0;
    float amp = 0.5;
    float norm = 0.0;
    for (int o = 0; o < 3; o++) {
        if (o >= octaves) {
            break;
        }
        sum += amp * wrapped_noise(add64(seed, uint(o) * 0x1F1F1Fu), p, period);
        norm += amp;
        p = p * 2.0 + vec3(17.1, 3.7, 9.3);
        period *= 2.0;
        amp *= 0.5;
    }
    return sum / norm;
}

// CR18 game mode's deck (SoftMarchReference.deckDensityGame): the reference's deck on noise periodic on DECK_PERIOD
// blocks, sampled at the point plus DriftAndTier.xy (the frame offset minus the mid drift, wrapped, plus a period).
float deck_density_game(float base, float top, uvec2 seed, vec3 p, float v) {
    // The noise moves the base by at most 10.5 blocks and the top by 4, and 0.55 'soft' inside both the deck is solid.
    // So most heights leave only one of the noises open, or none.
    float soft = max(6.0, v);
    if (p.y > max(top + 4.1, base + 10.6)) {
        return 0.0;
    }
    bool pastBase = p.y - base - 10.6 >= 0.55 * soft;
    bool underTop = top - 4.1 - p.y >= 0.55 * soft;
    if (pastBase && underTop) {
        return 1.0;
    }
    vec2 q = p.xz + DriftAndTier.xy;
    float amp = min(1.0, 45.0 / (1.5 * v));
    float below = base - 10.6 - p.y;
    float scud = -1.0;
    if (below > 0.0) {
        // Under any base there is only scud, and it needs its own noise above 0.60, more with depth.
        if (!(amp > 0.1)) {
            return 0.0;
        }
        scud = deck_fbm(seed ^ uvec2(0x5C0Du, 0u), vec3(q.x / 45.0, p.y / 18.0, q.y / 45.0), 2, DECK_PERIOD / 45.0);
        if (scud <= 0.599 + 0.25 * below / 36.0) {
            return 0.0;
        }
    }
    float baseHere = -1e9;
    if (!pastBase) {
        float broad = deck_fbm(seed, vec3(q.x / 420.0, 0.5, q.y / 420.0), 3, DECK_PERIOD / 420.0) - 0.5;
        float lump = deck_fbm(seed ^ uvec2(0x77u, 0u), vec3(q.x / 90.0, 0.5, q.y / 90.0), 2, DECK_PERIOD / 90.0) - 0.5;
        baseHere = base - 14.0 * broad - 7.0 * lump * min(1.0, 90.0 / (1.5 * v));
    }
    if (p.y >= baseHere) {
        float topHere = 1e9;
        if (!underTop) {
            topHere = top + 8.0 * (deck_fbm(seed ^ uvec2(0x99u, 0u), vec3(q.x / 600.0, 0.5, q.y / 600.0), 2,
                    DECK_PERIOD / 600.0) - 0.5);
        }
        return p.y <= topHere ? clamp(0.45 + min(p.y - baseHere, topHere - p.y) / soft, 0.0, 1.0) : 0.0;
    }
    if (p.y > baseHere - 36.0 && amp > 0.1) {
        if (scud < 0.0) {
            scud = deck_fbm(seed ^ uvec2(0x5C0Du, 0u), vec3(q.x / 45.0, p.y / 18.0, q.y / 45.0), 2, DECK_PERIOD / 45.0);
        }
        return clamp((scud - 0.60 - 0.25 * ((baseHere - p.y) / 36.0)) * 5.0 * amp, 0.0, 1.0);
    }
    return 0.0;
}

// The reference's deckDensity: a deck slab with a ragged, mottled base, a rolling top and scud below.
float deck_density(float base, float top, uvec2 seed, vec3 p, float v) {
    if (p.y < base - 40.0 || p.y > top + 12.0) {
        return 0.0;
    }
#ifndef RWG_REFERENCE_MARCH
    return deck_density_game(base, top, seed, p, v);
#else
    float broad = fbm2(seed, p.xz / 420.0, 3) - 0.5;
    float lump = fbm2(seed ^ uvec2(0x77u, 0u), p.xz / 90.0, 2) - 0.5;
    float lumpAmp = min(1.0, 90.0 / (1.5 * v));
    float baseHere = base - 14.0 * broad - 7.0 * lump * lumpAmp;
    float topHere = top + 8.0 * (fbm2(seed ^ uvec2(0x99u, 0u), p.xz / 600.0, 2) - 0.5);
    float d = 0.0;
    if (p.y >= baseHere && p.y <= topHere) {
        float into = min(p.y - baseHere, topHere - p.y);
        d = clamp(0.45 + into / max(6.0, v), 0.0, 1.0);
    }
    if (p.y < baseHere && p.y > baseHere - 36.0) {
        float amp = min(1.0, 45.0 / (1.5 * v));
        if (amp > 0.1) {
            float n = fbm3(seed ^ uvec2(0x5C0Du, 0u), vec3(p.x / 45.0, p.y / 18.0, p.z / 45.0), 2);
            float depthBelow = (baseHere - p.y) / 36.0;
            float s = (n - 0.60 - 0.25 * depthBelow) * 5.0 * amp;
            d = max(d, clamp(s, 0.0, 1.0));
        }
    }
    return d;
#endif
}

// The reference's Storm.bubbles: the largest ellipsoid value of a slot's bubbles at a point.
// Values up to 'least' may be left out, and any value from 'enough' on will do.
float storm_bubbles(int slot, vec3 p, float least, float enough) {
    float best = -1e9;
    for (int k = 0; k < BUBBLES_PER_STORM; k++) {
        vec4 b0 = texelFetch(CloudBubbles, ivec2(1 + 2 * k, slot), 0);
        float r0 = b0.a;
        if (!(r0 > 0.0)) {
            break;
        }
        float dx = p.x - b0.r;
        float dz = p.z - b0.b;
        float side = (dx * dx + dz * dz) / (r0 * r0);
        if (1.0 - side <= least) {
            continue;
        }
        float dy = (p.y - b0.g) / texelFetch(CloudBubbles, ivec2(2 + 2 * k, slot), 0).r;
        best = max(best, 1.0 - (side + dy * dy));
        if (best >= enough) {
            break;
        }
    }
    return best;
}

// The storm's stepped fade (game mode, 1 - hidden / 3; 1 in reference mode) (SoftMarchReference.stormFade).
float storm_fade(int slot) {
    return game_mode() ? 1.0 - texelFetch(CloudStorms, ivec2(STORM_SHAFT_TEXEL + 1, slot), 0).z / 3.0 : 1.0;
}

// The reference's early gates of a storm (SoftMarchReference.stormHeight): the unstretched height, or -1e30 outside.
float storm_height(int slot, vec3 pr, float v) {
    vec4 s0 = texelFetch(CloudStorms, ivec2(0, slot), 0);
    vec4 s1 = texelFetch(CloudStorms, ivec2(1, slot), 0);
    vec4 s2 = texelFetch(CloudStorms, ivec2(2, slot), 0);
    float baseY = s0.z;
    float exag = s0.w;
    float y = exag == 1.0 ? pr.y : baseY + (pr.y - baseY) / exag;
    if (y < baseY || y > s1.x + v) {
        return -1e30;
    }
    vec2 d = pr.xz - s0.xy;
    float far = max(s2.x, 4.0 * s2.y * s2.z) + s2.y * 1.6 * s2.z + v;
    if (dot(d, d) > far * far) {
        return -1e30;
    }
    return y;
}

// Taper from the parent updraft to the measured funnel axis. Skip noise outside the lowering.
float storm_wall(int slot, vec2 d, float dy, float v) {
    vec2 wall = texelFetch(CloudStorms, ivec2(STORM_TIER_TEXEL, slot), 0).zw;
    float drop = wall.x;
    float r = wall.y;
    if (!(drop > 0.0 && r > 0.0) || abs(dy) >= drop) return 0.0;
    vec2 axis = texelFetch(CloudStorms, ivec2(3, slot), 0).zw;
    float u = clamp(dot(d, axis) / max(1.0, dot(axis, axis)), 0.0, 1.0);
    vec2 delta = d - axis * u;
    float radius = r * (1.0 - 0.70 * u * (1.5 - u));
    float h = (dy / drop + .72 * u * u * u - .64) * 1.24;
    float q = dot(delta, delta) / (radius * radius) + h * h;
    if (q >= 1.3) return 0.0;
    uint seed = uint(texelFetch(CloudStorms, ivec2(STORM_SHAFT_TEXEL + 1, slot), 0).w);
    float n = fbm2(uvec2(seed, 0u), d / (.6 * r), 2);
    return clamp((1.0 - q + .6 * (n - .5)) / (.36 + v / r), 0.0, 1.0) * min(1.0, drop / v)
            * clamp(5.0 * (1.0 - abs(dy) / drop), 0.0, 1.0);
}

// The storm's tower part: the bubble tower and the flanking line, times its fade (SoftMarchReference.stormTower).
float storm_tower(int slot, vec3 pr, float v) {
    float fade = storm_fade(slot);
    if (!(fade > 0.0)) {
        return 0.0;
    }
    float y = storm_height(slot, pr, v);
    vec4 s0 = texelFetch(CloudStorms, ivec2(0, slot), 0);
    float lower = 0.0;
    if (game_mode() && abs(pr.y - s0.z) < 48.0) {
        lower = storm_wall(slot, pr.xz - s0.xy, pr.y - s0.z, v);
    }
    if (y < -1e29) return lower * fade;
    vec4 s1 = texelFetch(CloudStorms, ivec2(1, slot), 0);
    vec4 s2 = texelFetch(CloudStorms, ivec2(2, slot), 0);
    vec4 sh1 = texelFetch(CloudStorms, ivec2(STORM_SHAFT_TEXEL + 1, slot), 0);
    vec2 c = s0.xy;
    float baseY = s0.z;
    float topY = s1.x;
    float towerR = s2.y;
    float hs = s2.z;
    int flanks = int(s2.w);
    bool game = game_mode();
    uvec2 towerSeed = game ? uvec2(uint(sh1.w) ^ 0x70E1u, 0u) : uvec2(0x70E1u, 0u);
    vec3 no = game ? vec3(c.x, baseY, c.y) : vec3(0.0);
    vec2 d = pr.xz - c;
    float depth = topY - baseY;
    float hf = (y - baseY) / depth;
    float dl = length(d);
    float best = lower;
    if (dl < (3.2 * towerR + v) * hs) {
        // billow() is 0..1, so it moves sT by -0.464 wgt to 0.336 wgt.
        float wgt = 0.40 + 0.60 * min(1.0, hf * 4.0);
        float soft = 0.16 + 1.2 * v / towerR;
        float least = -0.34 * wgt;
        float enough = soft + 0.47 * wgt;
        float sT = storm_bubbles(slot, vec3(c.x + d.x / hs, pr.y, c.y + d.y / hs), least, enough);
        if (sT >= enough) {
            best = 1.0;
        } else if (sT > least) {
            float lambda = 0.40 * towerR;
            float b = billow(towerSeed, vec3((pr.x - no.x) / lambda, (pr.y - no.y) / (0.8 * lambda), (pr.z - no.z) / lambda),
                    1.5 * v / lambda);
            sT += 0.8 * (b - 0.58) * wgt;
            best = max(best, clamp(sT / soft, 0.0, 1.0));
        }
    }
    for (int k = 0; k < STORM_FLANKS; k++) {
        if (k >= flanks) {
            break;
        }
        ivec2 at = ivec2(STORM_FLANK_TEXEL + k * RECORD_TEXELS, slot);
        if (texelFetch(CloudStorms, at, 0).z > 0.0) {
            best = max(best, puff_density(1, at, c, vec2(0.0), vec3(pr.x, y, pr.z), v));
        }
    }
    return best * fade;
}

// The storm's anvil, times its fade (SoftMarchReference.stormAnvil).
float storm_anvil(int slot, vec3 pr, float v) {
    float fade = storm_fade(slot);
    if (!(fade > 0.0)) {
        return 0.0;
    }
    float y = storm_height(slot, pr, v);
    if (y < -1e29) {
        return 0.0;
    }
    vec4 s0 = texelFetch(CloudStorms, ivec2(0, slot), 0);
    vec4 s1 = texelFetch(CloudStorms, ivec2(1, slot), 0);
    vec4 s2 = texelFetch(CloudStorms, ivec2(2, slot), 0);
    vec4 s3 = texelFetch(CloudStorms, ivec2(3, slot), 0);
    vec2 c = s0.xy;
    float topY = s1.x;
    float anvilBase = s1.y;
    float overshoot = s1.w;
    float reach = s2.x;
    float towerR = s2.y;
    float hs = s2.z;
    vec3 no = game_mode() ? vec3(c.x, s0.z, c.y) : vec3(0.0);
    vec2 d = pr.xz - c;
    float aTop = topY - overshoot;
    if (!(y >= anvilBase - 30.0 && y <= aTop + v)) {
        return 0.0;
    }
    float u = d.x * s3.x + d.y * s3.y;
    float w = -d.x * s3.y + d.y * s3.x;
    float back = 1.6 * towerR * hs;
    float spread = game_mode() ? clamp(reach / back, 0.0, 1.0) : 1.0;
    if (!(spread > 0.0)) return 0.0;
    float front = max(reach, back);
    float fu = u >= 0.0 ? u / front : -u / back;
    float hw = 1.5 * towerR * hs + 0.48 * max(0.0, u);
    float g = abs(w) / hw;
    float fp = 1.0 - pow(fu * fu * fu + g * g * g, 1.0 / 3.0);
    float lambda = 0.5 * towerR;
    float amp = min(1.0, lambda / (1.5 * v));
    if (fp * 3.2 <= -0.31 * amp) {
        return 0.0;
    }
    float uf = clamp(u / front, 0.0, 1.0);
    float thick = aTop - anvilBase;
    float bottom = anvilBase + thick * 0.55 * uf;
    float ampM = min(1.0, 0.25 * towerR / (1.5 * v));
    float sag = ampM * (1.0 - uf) * 22.0
            * max(0.0, fbm2(uvec2(0x3A33u, 0u), vec2(pr.x - no.x, pr.z - no.z) / (0.22 * towerR), 2) - 0.45);
    bottom -= sag;
    float sv = min(y - bottom, aTop - y) / max(4.0, max(v * 0.5, thick * 0.18));
    float n = fbm3(uvec2(0xA411u, 0u), vec3(u / (3.0 * lambda), (pr.y - no.y) / (0.12 * lambda), w / lambda), 2) - 0.5;
    float sa = min(fp * 3.2, sv) + 0.6 * amp * n;
    return clamp(sa / (0.2 + 0.8 * v / towerR), 0.0, 1.0) * (0.5 - 0.25 * uf) * fade * spread;
}

// The reference's stormDensity of one slot: the bubble tower, the anvil, the flanking line.
float one_storm(int slot, vec3 pr, float v) {
    return max(storm_tower(slot, pr, v), storm_anvil(slot, pr, v));
}

float storm_density(vec3 p, float v) {
    float best = 0.0;
    for (int slot = 0; slot < storm_slots(); slot++) {
        if (!(texelFetch(CloudStorms, ivec2(0, slot), 0).w >= 1.0)) {
            continue;
        }
        best = max(best, one_storm(slot, p, v));
        if (best >= 1.0) {
            return best;
        }
    }
    return best;
}

// The reference's density: 0 is clear air, 1 a dense core, for a sample footprint v (blocks).
// Keep the strongest weighted slab. Return its voxel shape and coverage separately: the view ray
// quantizes the shape first, then fades it continuously. Light rays use their product directly.
float deck_shape(vec4 low, vec4 mid, float edge, vec3 p, float v, out float coverage) {
    float best = 0.0;
    coverage = 0.0;
    if (mid.a == 2.0) {
        float weight = clamp(mid.b, 0.0, 1.0) * edge;
        float shape = deck_density(mid.r, mid.g, seed_of(DeckSeedMid), p, v);
        if (shape * weight > 0.0) {
            best = shape;
            coverage = weight;
        }
    }
    if (low.a == 2.0) {
        float weight = clamp(low.b, 0.0, 1.0) * edge;
        float shape = deck_density(low.r, low.g, seed_of(DeckSeedLow), p, v);
        if (shape * weight > best * coverage) {
            best = shape;
            coverage = weight;
        }
    }
    return best;
}

// Coverage applies to the ray. Reapplying it to every voxel would make sparse decks opaque.
// Use the march's 1.5% termination tolerance within the covered share.
float visible_share(float T, float coverage) {
    if (coverage >= 1.0) return 1.0;
    float left = coverage - (1.0 - T);
    return left > 0.015 * coverage ? left / T : 0.0;
}

// storms false leaves the storms out (game mode, the ray outside every storm's envelope).
float shape_density(vec3 p, float v, bool storms, out float coverage) {
    coverage = 1.0;
    if (p.y < Slab.y || p.y > Slab.z) {
        return 0.0;
    }
    float scale = game_mode() ? DriftAndTier.w : 1.0;
    bool game = game_mode();
    float d = !game || p.y >= Bands.x - 0.01 && p.y <= Bands.y + v + 0.01 ? cumulus_density(p, v) : 0.0;
    if (d >= 1.0) {
        return d * scale;
    }
    float slab = 0.0;
    if (!game || p.y >= Bands.z - 0.01 && p.y <= Bands.w + 0.01) {
        vec4 low;
        vec4 mid;
        float edge;
        layer_slabs(p.xz, low, mid, edge);
        slab = deck_shape(low, mid, edge, p, v, coverage);
    }
    if (storms) {
        d = max(d, storm_density(p, v));
    }
    if (slab * coverage > d) d = slab;
    else coverage = 1.0;
    return d * scale;
}

float density(vec3 p, float v) {
    float coverage;
    float rho = shape_density(p, v, true, coverage);
    return rho * coverage;
}

// ------------------------------------------------------------------------------- CR18 per-object tiers ---

// The voxel width of a tier code's current tier (old false) or previous one (old true); 0 for none (StyleCTiers).
float tier_width(float code, bool old) {
    int c = int(code + 0.5);
    int n = old ? (c >> 3) & 7 : c & 7;
    return n == 0 ? 0.0 : 4.0 * float(1 << (n - 1));
}

// A tier code's hand-over phase: 0 settled, 1 (old 2/3, new 1/3), 2 (old 1/3, new 2/3).
int tier_phase(float code) {
    return min(2, int(code + 0.5) >> 6);
}

// A record's tier code from its t1.y (StyleCTiers.recordCode): 0 for a reference layer top.
float record_code(float t1y) {
    float c = t1y - 60000.0;
    return c >= 0.5 && c < 256.0 ? c : 0.0;
}

// The centre of the voxel of width w (and height w / 2) holding p, on the walk's anchored grid (SoftMarchReference.snap).
vec3 snap_voxel(vec3 p, float w) {
    vec3 size = vec3(w, 0.5 * w, w);
    return AnchorPos.xyz + (floor((p - AnchorPos.xyz) / size) + 0.5) * size;
}

// One part sampled at a point with a footprint: kind 0 a cumulus record at 'at', 1 a storm's tower, 2 its anvil.
float part_at(int kind, ivec2 at, int slot, vec3 q, float w) {
    if (q.y < Slab.y || q.y > Slab.z) {
        return 0.0;
    }
    if (kind == 0) {
        return puff_density(0, at, RecordGrid.xy, DriftAndTier.xy, q, w);
    }
    return kind == 1 ? storm_tower(slot, q, w) : storm_anvil(slot, q, w);
}

// CR18 fix round 2: a storm part's tier (the CPU packs it from the part's NEAREST point, StyleCTiers.chooseNear) is at most
// the walk's voxel at that point, and the part is sampled at max(tier, v): the far side of a kilometre-wide anvil takes the
// walk's own voxel, so a storm overhead is never drawn on the coarse voxels of its farthest point.
// A part on its own tier (SoftMarchReference.tiered): at the centre of its voxel of width max(tier, v) with that
// footprint; in a hand-over the old and the new voxelisations weighted 2/3 and 1/3, then 1/3 and 2/3; code 0 at the walk's
// voxel. Returns the density, the dominant voxelisation's width and centre.
float tiered(float code, int kind, ivec2 at, int slot, vec3 p, float v, out float width, out vec3 centre) {
    float wNew = tier_width(code, false);
    bool own = wNew > 0.0;
    width = own ? max(wNew, v) : v;
    centre = own ? snap_voxel(p, width) : p;
    float rn = part_at(kind, at, slot, centre, width);
    int phase = tier_phase(code);
    float wOld = tier_width(code, true);
    if (!own || phase == 0 || !(wOld > 0.0)) {
        return rn;
    }
    float wo = max(wOld, v);
    vec3 co = snap_voxel(p, wo);
    // Leave this as a second call: one call in a two-pass loop makes the whole march draw at half the speed.
    float ro = part_at(kind, at, slot, co, wo);
    float k = phase == 1 ? 2.0 / 3.0 : 1.0 / 3.0;
    if (k > 0.5) {
        width = wo;
        centre = co;
    }
    return k * ro + (1.0 - k) * rn;
}

// The view march's density at walk voxel p of width v (SoftMarchReference.viewDensity): in game mode every record and
// storm part on its own tier, the decks on the walk's voxel; the strongest one's voxel in width and centre.
float view_density(vec3 p, float v, bool storms, out float width, out vec3 centre, out float coverage) {
    width = v;
    centre = p;
    coverage = 1.0;
#ifdef RWG_REFERENCE_MARCH
    return shape_density(p, v, storms, coverage);
#else
    if (p.y < Slab.y - 64.0 || p.y > Slab.z + 64.0) {
        return 0.0;
    }
    float best = 0.0;
    float w;
    vec3 c;
    ivec2 c0 = ivec2(floor((p.xz - RecordGrid.xy) / RecordGrid.z));
    int side = int(RecordGrid.w);
    for (int iz = max(c0.y - 1, 0); iz <= min(c0.y + 1, side - 1); iz++) {
        for (int ix = max(c0.x - 1, 0); ix <= min(c0.x + 1, side - 1); ix++) {
            ivec2 at = ivec2(ix * RECORD_TEXELS, iz);
            if (!(texelFetch(CloudRecords, at, 0).z > 0.0)) {
                continue;
            }
            float code = record_code(texelFetch(CloudRecords, at + ivec2(1, 0), 0).y);
            float r = tiered(code, 0, at, 0, p, v, w, c);
            if (r > best) {
                best = r;
                width = w;
                centre = c;
            }
        }
    }
    if (!(best >= 1.0) && p.y >= Slab.y && p.y <= Slab.z) {
        vec4 low;
        vec4 mid;
        float edge;
        layer_slabs(p.xz, low, mid, edge);
        float weight;
        float d = deck_shape(low, mid, edge, p, v, weight);
        if (d * weight > best) {
            best = d;
            coverage = weight;
            width = v;
            centre = p;
        }
    }
    if (storms && !(best * coverage >= 1.0)) {
        for (int slot = 0; slot < storm_slots(); slot++) {
            if (!(texelFetch(CloudStorms, ivec2(0, slot), 0).w >= 1.0)) {
                continue;
            }
            vec4 tier = texelFetch(CloudStorms, ivec2(STORM_TIER_TEXEL, slot), 0);
            float r = tiered(tier.x, 1, ivec2(0), slot, p, v, w, c);
            if (r > best * coverage) {
                best = r;
                coverage = 1.0;
                width = w;
                centre = c;
            }
            r = tiered(tier.y, 2, ivec2(0), slot, p, v, w, c);
            if (r > best * coverage) {
                best = r;
                coverage = 1.0;
                width = w;
                centre = c;
            }
            if (best * coverage >= 1.0) {
                break;
            }
        }
    }
    return best * DriftAndTier.w;
#endif
}

// The opacity a walk voxel of width v takes from an object voxel of width w whose own opacity is a (SoftMarchReference.subAlpha).
float sub_alpha(float a, float v, float w) {
    return w > v ? 1.0 - pow(1.0 - a, v / w) : a;
}

// ----------------------------------------------------------------------------------------- lighting ---

float hg_norm(float cosT, float g) {
    float den = 1.0 + g * g - 2.0 * g * cosT;
    return (1.0 - g * g) / (den * sqrt(den));
}

// The reference's tauAlong: optical depth from a point along a direction, inside the field's slab.
float tau_along(vec3 p, vec3 d, float v0, int maxSteps) {
    float t0 = 0.0;
    float t1 = LIGHT_T_MAX;
    float lo = Slab.y;
    float hi = Slab.z;
    if (d.y > 1e-4) {
        t0 = max(0.0, (lo - p.y) / d.y);
        t1 = min(t1, (hi - p.y) / d.y);
    } else if (d.y < -1e-4) {
        t0 = max(0.0, (hi - p.y) / d.y);
        t1 = min(t1, (lo - p.y) / d.y);
    } else if (p.y < lo || p.y > hi) {
        return 0.0;
    }
    if (t1 <= t0) {
        return 0.0;
    }
    float tau = 0.0;
    float step = max(v0 * 0.6, (t1 - t0) / 60.0);
    float t = t0 + step * 0.5;
    int n = 0;
    for (int i = 0; i < 32; i++) {
        if (!(t < t1 && n < maxSteps)) {
            break;
        }
        float rho = density(p + d * t, max(v0, step));
        tau += SIGMA_LIGHT * rho * step;
        if (tau > 30.0) {
            return tau;
        }
        t += step;
        step *= 1.28;
        n++;
    }
    return tau;
}

// The reference's sky: the sky colour of a direction, the haze target (no sun disc, moon or stars).
vec3 sky_colour(vec3 d) {
    float e = asin(clamp(d.y, -1.0, 1.0));
    float t = e > 0.0 ? 1.0 - exp(-e / 0.30) : 0.0;
    vec3 c = SkyHorizon.rgb + (SkyZenith.rgb - SkyHorizon.rgb) * t;
    if (e < 0.0) {
        c *= 1.0 - 0.18 * min(1.0, -e / 0.4);
    }
    bool lightIsSun = SkyZenith.a >= 0.5;
    vec3 sun = lightIsSun ? LightDirFlash.xyz : -LightDirFlash.xyz;
    if (!lightIsSun) {
        float cm = clamp(-dot(d, sun), -1.0, 1.0);
        float ang = acos(cm);
        float g = 0.050 * exp(-ang / 0.16) + 0.012 * exp(-ang / 0.7);
        c += vec3(0.55, 0.66, 0.95) * g;
    }
    if (SkyHorizon.a > 0.0) {
        float x = atan(d.z, d.x) - atan(sun.z, sun.x);
        float daz = abs(x - TAU * roundEven(x / TAU));
        float wgt = SkyHorizon.a * exp(-(daz / 0.95) * (daz / 0.95)) * exp(-max(0.0, e) / 0.32) * (e < -0.05 ? 0.4 : 1.0);
        c = c * (1.0 - wgt) + GlowColour.rgb * wgt;
    }
    return c;
}

vec3 cloud_band(vec3 c, float bands) {
    float y = dot(c, vec3(0.2126, 0.7152, 0.0722));
    if (y <= 1e-6) {
        return c;
    }
    float g = pow(y, 1.0 / 2.2);
    float gq = (floor(g * bands) + 0.5) / bands;
    return c * pow(gq / g, 2.2);
}

float quant_alpha(float a) {
    if (a < 0.10) {
        return 0.0;
    }
    if (a < 0.42) {
        return 1.0 / 3.0;
    }
    if (a < 0.78) {
        return 2.0 / 3.0;
    }
    return 1.0;
}

// The composite's encoding: hue-preserving shoulder above 0.8, then sRGB, quantised to 8 bits.
vec3 cloud_encode(vec3 c) {
    float m = max(c.r, max(c.g, c.b));
    if (m > 0.8) {
        float mm = 0.8 + (m - 0.8) / (1.0 + (m - 0.8) * 1.5);
        c *= mm / m;
    }
    vec3 x = clamp(c, 0.0, 1.0);
    vec3 s = mix(x * 12.92, 1.055 * pow(x, vec3(1.0 / 2.4)) - 0.055, step(0.0031308, x));
    return floor(clamp(s, 0.0, 1.0) * 255.0 + 0.5) / 255.0;
}

// ------------------------------------------------------------------------------- CR18 game mode extras ---

// The ray's distances inside a vertical cylinder of 'radius' around offset 'off', from 0 (SoftMarchReference.crossing).
bool ray_circle(vec2 off, vec3 dir, float a, float radius, out vec2 span) {
    float cc = dot(off, off) - radius * radius;
    span = vec2(1e30, -1e30);
    if (a < 1e-12) {
        if (cc <= 0.0) {
            span = vec2(0.0, 1e30);
            return true;
        }
        return false;
    }
    float b = off.x * dir.x + off.y * dir.z;
    float disc = b * b - a * cc;
    if (disc < 0.0) {
        return false;
    }
    float root = sqrt(disc);
    float tb = (-b + root) / a;
    if (tb < 0.0) {
        return false;
    }
    span = vec2(max(0.0, (-b - root) / a), tb);
    return true;
}

// The ray's distances between heights y0 and y1, from 0 (SoftMarchReference.band).
bool ray_band(float y, float dy, float y0, float y1, out vec2 span) {
    span = vec2(1e30, -1e30);
    if (abs(dy) < 1e-9) {
        if (y >= y0 && y <= y1) {
            span = vec2(0.0, 1e30);
            return true;
        }
        return false;
    }
    float ta = (y0 - y) / dy;
    float tb = (y1 - y) / dy;
    if (max(ta, tb) < 0.0) {
        return false;
    }
    span = vec2(max(0.0, min(ta, tb)), max(ta, tb));
    return true;
}

// Widens 'env' by the intersection of a cylinder crossing and a band crossing (SoftMarchReference.hull).
void hull(inout vec2 env, bool hitA, vec2 a, bool hitB, vec2 b) {
    if (!hitA || !hitB) {
        return;
    }
    float lo = max(a.x, b.x);
    float hi = min(a.y, b.y);
    if (lo <= hi) {
        env = vec2(min(env.x, lo), max(env.y, hi));
    }
}

// Where storms and their rain can have density along the ray (SoftMarchReference.stormEnvelope): for the towers, the
// shafts and the anvils, the hull of the ray's stretches inside both the part's cylinder and its height band. Empty is
// (1e30, -1e30).
void storm_envelope(vec3 o, vec3 dir, out vec2 tower, out vec2 shaft, out vec2 anvil) {
    tower = vec2(1e30, -1e30);
    shaft = vec2(1e30, -1e30);
    anvil = vec2(1e30, -1e30);
    float a = dir.x * dir.x + dir.z * dir.z;
    float m = STORM_ENVELOPE_MARGIN;
    for (int slot = 0; slot < storm_slots(); slot++) {
        vec4 s0 = texelFetch(CloudStorms, ivec2(0, slot), 0);
        if (!(s0.w >= 1.0)) {
            continue;
        }
        vec4 s1 = texelFetch(CloudStorms, ivec2(1, slot), 0);
        vec4 s2 = texelFetch(CloudStorms, ivec2(2, slot), 0);
        vec4 sh0 = texelFetch(CloudStorms, ivec2(STORM_SHAFT_TEXEL, slot), 0);
        vec4 sh1 = texelFetch(CloudStorms, ivec2(STORM_SHAFT_TEXEL + 1, slot), 0);
        float baseY = s0.z;
        float exag = s0.w;
        float towerR = s2.y;
        float hs = s2.z;
        float aTop = s1.x - s1.w;
        vec2 off = o.xz - s0.xy;
        vec2 c;
        vec2 b;
        bool hc = ray_circle(off, dir, a, max((3.2 * towerR + 128.0) * hs, 4.1 * towerR + 128.0) + m, c);
        float drop = texelFetch(CloudStorms, ivec2(STORM_TIER_TEXEL, slot), 0).z;
        bool hb = ray_band(o.y, dir.y, baseY - drop - m, baseY + (s1.x + 128.0 - baseY) * exag + m, b);
        hull(tower, hc, c, hb, b);
        if (sh0.z > 0.0) {
            hc = ray_circle(o.xz - sh0.xy, dir, a, sh0.z + 128.0 + m, c);
            hb = ray_band(o.y, dir.y, sh1.x - m, sh1.y + m, b);
            hull(shaft, hc, c, hb, b);
        }
        hc = ray_circle(off, dir, a, max(s2.x, 4.0 * towerR * hs) + towerR * 1.6 * hs + 128.0 + m, c);
        hb = ray_band(o.y, dir.y, baseY + (s1.y - 30.0 - baseY) * exag - m, baseY + (aTop + 128.0 - baseY) * exag + m, b);
        hull(anvil, hc, c, hb, b);
    }
}

// Whether ray distance t may hold storm or rain density (SoftMarchReference.inStorm).
bool in_storm(float t, vec2 tower, vec2 shaft, vec2 anvil) {
    return t >= tower.x && t <= tower.y || t >= shaft.x && t <= shaft.y || t >= anvil.x && t <= anvil.y;
}

// A jump target kept short of where any part of a storm begins (SoftMarchReference.stormClamp).
float storm_clamp(float t, float target, vec2 tower, vec2 shaft, vec2 anvil) {
    float next = target;
    if (t < tower.x) {
        next = min(next, tower.x);
    }
    if (t < shaft.x) {
        next = min(next, shaft.x);
    }
    if (t < anvil.x) {
        next = min(next, anvil.x);
    }
    return next;
}

// The distance to a box from the signed gaps along its axes (SoftMarchReference.boxDistance).
float box_distance(vec3 g) {
    return length(max(g, vec3(0.0)));
}

// How far p may move before a voxel up to v wide can find storm density, or rain when it is drawn
// (SoftMarchReference.stormGap): per part, the distance to its bounding shape grown by the widest voxel it is sampled at,
// less 0.75 of that width; the tower's gate and grown bubbles, the anvil's box, the flanks' and shafts' cylinders.
// A gap of at most 'need' is no use to the caller, so any value up to it will do then.
float storm_gap(vec3 p, float v, bool rain, float need) {
    float best = 1e30;
    for (int slot = 0; slot < storm_slots(); slot++) {
        vec4 s0 = texelFetch(CloudStorms, ivec2(0, slot), 0);
        if (!(s0.w >= 1.0)) {
            continue;
        }
        vec4 sh1 = texelFetch(CloudStorms, ivec2(STORM_SHAFT_TEXEL + 1, slot), 0);
        if (!(1.0 - sh1.z / 3.0 > 0.0)) {
            continue;
        }
        vec4 s1 = texelFetch(CloudStorms, ivec2(1, slot), 0);
        vec4 s2 = texelFetch(CloudStorms, ivec2(2, slot), 0);
        vec4 s3 = texelFetch(CloudStorms, ivec2(3, slot), 0);
        vec4 tier = texelFetch(CloudStorms, ivec2(STORM_TIER_TEXEL, slot), 0);
        vec2 c = s0.xy;
        float baseY = s0.z;
        float exag = s0.w;
        float topY = s1.x;
        float aTop = topY - s1.w;
        float towerR = s2.y;
        float hs = s2.z;
        vec2 e = p.xz - c;
        float dl = length(e);
        float wide = max(v, max(tier_width(tier.x, false), tier_width(tier.x, true)));
        float wideA = max(v, max(tier_width(tier.y, false), tier_width(tier.y, true)));
        float storm = 1e30;
        if (tier.z > 0.0) {
            float bound = length(s3.zw) + 1.15 * tier.w;
            storm = box_distance(vec3(dl - bound, abs(p.y - baseY) - tier.z, -1.0));
        }
        float u = e.x * s3.x + e.y * s3.y;
        float w = -e.x * s3.y + e.y * s3.x;
        float back = 1.6 * towerR * hs;
        float front = max(s2.x, back);
        float hwMax = 1.5 * towerR * hs + 0.48 * front;
        float gy = max(baseY + (max(baseY, s1.y - 30.0) - baseY) * exag - p.y, p.y - (baseY + (aTop + wideA - baseY) * exag));
        best = min(best, box_distance(vec3(max(u - 1.094 * front, -1.094 * back - u), abs(w) - 1.094 * hwMax, gy))
                - 0.75 * wideA);
        int flanks = int(s2.w);
        for (int k = 0; k < STORM_FLANKS; k++) {
            if (k >= flanks) {
                break;
            }
            vec4 head = texelFetch(CloudStorms, ivec2(STORM_FLANK_TEXEL + k * RECORD_TEXELS, slot), 0);
            if (!(head.z > 0.0)) {
                continue;
            }
            vec4 layer = texelFetch(CloudStorms, ivec2(STORM_FLANK_TEXEL + k * RECORD_TEXELS + 1, slot), 0);
            float fh = length(p.xz - (c + head.xy)) - (layer.z + wide);
            float fy = max(baseY - p.y, p.y - (baseY + (head.w + wide) * exag));
            storm = min(storm, box_distance(vec3(fh, fy, -1.0)));
        }
        best = min(best, storm - 0.75 * wide);
        vec4 sh0 = texelFetch(CloudStorms, ivec2(STORM_SHAFT_TEXEL, slot), 0);
        if (rain && sh0.z > 0.0) {
            float rr = length(p.xz - sh0.xy) - sh0.z;
            float ry = max(sh1.x - p.y, p.y - sh1.y);
            best = min(best, box_distance(vec3(rr, ry, -1.0)) - 0.75 * v);
        }
        // The bubbles last: the tower's gate bounds their gap from below.
        float gate = max(max(baseY - p.y, p.y - (baseY + (topY + wide - baseY) * exag)), dl - (3.2 * towerR + wide) * hs);
        if (best > need && gate - 0.75 * wide < best) {
            float close = max(gate, need + 0.75 * wide);
            float bubble = 1e30;
            for (int k = 0; k < BUBBLES_PER_STORM; k++) {
                vec4 b0 = texelFetch(CloudBubbles, ivec2(1 + 2 * k, slot), 0);
                if (!(b0.a > 0.0)) {
                    break;
                }
                float ra = 1.156 * b0.a * hs;
                float rb = 1.156 * texelFetch(CloudBubbles, ivec2(2 + 2 * k, slot), 0).r;
                vec2 bxz = p.xz - (c + (b0.rb - c) * hs);
                float by = p.y - b0.g;
                float hb = length(bxz);
                float kk = sqrt(hb * hb / (ra * ra) + by * by / (rb * rb));
                bubble = min(bubble, max((kk - 1.0) * min(ra, rb), box_distance(vec3(hb - ra, abs(by) - rb, -1.0))));
                if (bubble <= close) {
                    break;
                }
            }
            best = min(best, max(gate, bubble) - 0.75 * wide);
        }
        if (best <= need) {
            return best;
        }
    }
    return best;
}

// The voxel width at a ray distance: 4 blocks to 600, doubling each time the distance doubles, up to 128.
float voxel_size(float t) {
    float v = 4.0;
    float dd = 600.0;
    while (t > dd && v < 128.0) {
        v *= 2.0;
        dd *= 2.0;
    }
    return v;
}

// How far the march may jump from t inside the storm envelope (SoftMarchReference.stormSkip); t itself for no gain.
float storm_skip(float t, float v, vec3 o, vec3 dir, bool rain) {
    vec3 p = o + dir * t;
    float g = 1e30;
    float width = v;
    for (int look = 0; look < 2; look++) {
        // The march takes no jump of 2 voxels or less.
        g = min(g, storm_gap(p, width, rain, 2.0 * v + 1.0) - 1.0);
        if (g <= 2.0 * v) {
            return t;
        }
        float vEnd = voxel_size(t + max(0.0, g));
        if (!(vEnd > width)) {
            break;
        }
        width = vEnd;
    }
    return g > 0.0 ? t + g : t;
}

// The narrowest voxel any drawn storm part is sampled at; 0 when a drawn storm has no tier (SoftMarchReference.stormWalk).
float storm_walk() {
    float narrowest = 1e30;
    for (int slot = 0; slot < storm_slots(); slot++) {
        if (!(texelFetch(CloudStorms, ivec2(0, slot), 0).w >= 1.0) || !(storm_fade(slot) > 0.0)) {
            continue;
        }
        vec4 tier = texelFetch(CloudStorms, ivec2(STORM_TIER_TEXEL, slot), 0);
        for (int k = 0; k < 2; k++) {
            float code = k == 0 ? tier.x : tier.y;
            float wn = tier_width(code, false);
            float wo = tier_width(code, true);
            if (!(wn > 0.0) || !(wo > 0.0)) {
                return 0.0;
            }
            narrowest = min(narrowest, min(wn, wo));
        }
    }
    return narrowest < 1e29 ? narrowest : 0.0;
}

// The walk tier index of a voxel width: 4 is 0, 128 is 5.
int walk_tier(float v) {
    int n = 0;
    for (int i = 0; i < 5; i++) {
        if (4.0 * float(1 << i) < v) {
            n++;
        }
    }
    return n;
}

// The widest record tier a walk voxel of width v can meet (SoftMarchReference.tierMapWidth): at least v.
float tier_map_width(float v) {
    int idx = (int(Tiers.x + 0.5) >> (3 * walk_tier(v))) & 7;
    return max(v, 4.0 * float(1 << min(5, idx)));
}

// The ray distance from which a record wider than walk voxels v can be met (SoftMarchReference.tierFrom).
float tier_from(float v) {
    int n = walk_tier(v);
    int packed = int((n < 3 ? Tiers.y : Tiers.z) + 0.5);
    int units = (packed >> (8 * (n - 3 * (n / 3)))) & 255;
    return units >= 255 ? 1e30 : float(units) * v;
}

// The walk's voxel width at t (SoftMarchReference.walkWidth): inside a tower's or an anvil's stretch, outside the shafts'
// and outside the bands where a cumulus or a deck could be found, the narrowest storm tier; elsewhere the distance's.
float walk_width(float t, vec3 o, vec3 dir, vec2 tower, vec2 shaft, vec2 anvil, float stormWalk) {
    float v = voxel_size(t);
    if (!(stormWalk > v)) {
        return v;
    }
    bool part = t >= tower.x && t <= tower.y || t >= anvil.x && t <= anvil.y;
    if (!part || t >= shaft.x && t <= shaft.y) {
        return v;
    }
    float y = o.y + dir.y * t;
    float w = max(stormWalk, tier_map_width(v));
    float qc = w * 0.25 + 1.0;
    if (Bands.x <= Bands.y && y >= Bands.x - qc && y <= Bands.y + w + qc) {
        return v;
    }
    float qd = stormWalk * 0.25 + 1.0;
    if (Bands.z <= Bands.w && y >= Bands.z - qd && y <= Bands.w + qd) {
        return v;
    }
    return stormWalk;
}

// Where the march may jump from t (SoftMarchReference.skipTo); t itself when it may not.
float skip_to(float t, float v, vec3 o, vec3 dir, float t1) {
    vec2 p = o.xz + dir.xz * t;
    vec2 g = floor((p - RecordGrid.xy) / RecordGrid.z);
    float side = RecordGrid.w;
    float tSkip;
    if (g.x < 0.0 || g.y < 0.0 || g.x >= side || g.y >= side) {
        vec2 tl = floor((p - FieldOrigin.xy) / FieldOrigin.z);
        if (tl.x >= 0.0 && tl.y >= 0.0 && tl.x < 256.0 && tl.y < 256.0) {
            return t;
        }
        vec2 lo = RecordGrid.xy;
        vec2 hi = RecordGrid.xy + vec2(side * RecordGrid.z);
        float enter = -1e30;
        float leave = 1e30;
        if (dir.x != 0.0) {
            float a = (lo.x - o.x) / dir.x;
            float b = (hi.x - o.x) / dir.x;
            enter = max(enter, min(a, b));
            leave = min(leave, max(a, b));
        } else if (o.x < lo.x || o.x > hi.x) {
            leave = -1e30;
        }
        if (dir.z != 0.0) {
            float a = (lo.y - o.z) / dir.z;
            float b = (hi.y - o.z) / dir.z;
            enter = max(enter, min(a, b));
            leave = min(leave, max(a, b));
        } else if (o.z < lo.y || o.z > hi.y) {
            leave = -1e30;
        }
        bool meets = leave >= enter;
        tSkip = meets && enter > t ? enter : (meets && leave > t ? t : t1);
    } else {
        vec4 head = texelFetch(CloudRecords, ivec2(int(g.x) * RECORD_TEXELS, int(g.y)), 0);
        if (head.z > 0.0 || !(head.w >= 0.5)) {
            return t;
        }
        if (head.w < 0.75 && v > AnchorPos.w) {
            // Only the 3 by 3 neighbourhood is empty: safe for small voxels alone (SoftCloudRecords.nearSkipWidth).
            return t;
        }
        vec2 cl = RecordGrid.xy + g * RecordGrid.z;
        float tx = dir.x > 0.0 ? (cl.x + RecordGrid.z - o.x) / dir.x : (dir.x < 0.0 ? (cl.x - o.x) / dir.x : 1e30);
        float tz = dir.z > 0.0 ? (cl.y + RecordGrid.z - o.z) / dir.z : (dir.z < 0.0 ? (cl.y - o.z) / dir.z : 1e30);
        tSkip = min(tx, tz);
    }
    return min(tSkip, t1);
}

// Where the ray at t (height y) next enters the cumulus band widened for record voxels w or the deck band widened by q,
// at most 'next'; -1 inside one (SoftMarchReference.bandLanding).
float band_landing(float y, vec3 o, vec3 dir, float w, float q, float next) {
    float qc = w * 0.25 + 1.0;
    for (int i = 0; i < 2; i++) {
        vec2 b = i == 0 ? vec2(Bands.x - qc, Bands.y + w + qc) : vec2(Bands.z - q, Bands.w + q);
        if (!(b.x <= b.y)) {
            continue;
        }
        if (y >= b.x && y <= b.y) {
            return -1.0;
        }
        if (dir.y > 0.0 && y < b.x) {
            next = min(next, (b.x - o.y) / dir.y);
        } else if (dir.y < 0.0 && y > b.y) {
            next = min(next, (b.y - o.y) / dir.y);
        }
    }
    return next;
}

// Where the march may jump from t by height at voxel width v (SoftMarchReference.bandSkip); t itself inside a band. From
// where a record wider than v can be met (the tier map), the cumulus band is widened for it.
float band_skip(float t, float v, vec3 o, vec3 dir, float t1) {
    float y = o.y + dir.y * t;
    float q = v * 0.25 + 1.0;
    float wide = tier_map_width(v);
    float from = tier_from(v);
    float w = t >= from ? wide : v;
    float next = band_landing(y, o, dir, w, q, t1);
    if (next < 0.0) {
        return t;
    }
    if (w < wide && next > from) {
        float again = band_landing(y, o, dir, wide, q, next);
        next = again < 0.0 ? max(t, from) : again;
    }
    if (v < 128.0) {
        next = min(next, 150.0 * v);
    }
    return max(t, min(next, t1));
}

// The face through which the ray entered the voxel of width v holding ray distance t (SoftMarchReference.entryAxis).
int entry_axis(float t, float v, vec3 oL, vec3 dir) {
    float vy = v * 0.5;
    vec3 q = oL + dir * (t + 1e-4 * v);
    vec3 i = floor(q / vec3(v, vy, v));
    float ex = dir.x > 0.0 ? (i.x * v - oL.x) / dir.x : (dir.x < 0.0 ? ((i.x + 1.0) * v - oL.x) / dir.x : -1e30);
    float ey = dir.y > 0.0 ? (i.y * vy - oL.y) / dir.y : (dir.y < 0.0 ? ((i.y + 1.0) * vy - oL.y) / dir.y : -1e30);
    float ez = dir.z > 0.0 ? (i.z * v - oL.z) / dir.z : (dir.z < 0.0 ? ((i.z + 1.0) * v - oL.z) / dir.z : -1e30);
    return ex >= ey && ex >= ez ? 0 : (ey >= ez ? 1 : 2);
}

float smooth_step(float e0, float e1, float x) {
    float t = clamp((x - e0) / (e1 - e0), 0.0, 1.0);
    return t * t * (3.0 - 2.0 * t);
}

// The reference's rain on the shared RainShaft envelope (SoftMarchReference.rainDensity).
float rain_density(vec3 p, float v) {
    float d = 0.0;
    for (int slot = 0; slot < storm_slots(); slot++) {
        if (!(texelFetch(CloudStorms, ivec2(0, slot), 0).w >= 1.0)) {
            continue;
        }
        vec4 sh0 = texelFetch(CloudStorms, ivec2(STORM_SHAFT_TEXEL, slot), 0);
        if (!(sh0.z > 0.0)) {
            continue;
        }
        vec4 sh1 = texelFetch(CloudStorms, ivec2(STORM_SHAFT_TEXEL + 1, slot), 0);
        if (p.y < sh1.x || p.y > sh1.y) {
            continue;
        }
        vec2 e = p.xz - sh0.xy;
        float r = length(e);
        if (r >= sh0.z) {
            continue;
        }
        float wall = 1.0 - smooth_step(0.55 * sh0.z, sh0.z, r);
        float streak = noise(uvec2(uint(sh1.w) ^ 0x5A1u, 0u), vec3(e.x / 70.0, p.y / 600.0, e.y / 70.0));
        float amp = min(1.0, 70.0 / (1.5 * v));
        float fall = 0.55 + 0.45 * smooth_step(sh1.x, sh1.y, p.y);
        d = max(d, sh0.w * (1.0 - sh1.z / 3.0) * wall * fall * (0.75 + 0.5 * amp * (streak - 0.5)));
    }
    return d;
}

float quant_rain(float a) {
    if (a < 0.025) {
        return 0.0;
    }
    if (a < 0.075) {
        return 0.05;
    }
    if (a < 0.15) {
        return 0.10;
    }
    if (a < 0.28) {
        return 0.20;
    }
    return 0.35;
}

// One voxel of cloud (the reference's shadeVoxel: light march, phase, leak, face factors, sky-dome ambient, ground bounce,
// aerial haze toward the sky colour of the ray, bands) or of rain (SoftMarchReference.shadeRain: the upward ray alone).
// Alpha is 0 when the voxel is clear.
vec3 shade(bool rain, Voxel x, vec3 dir, vec3 skyHere, out float alpha) {
    vec3 c = x.centre;
    float v = x.width;
    alpha = rain ? quant_rain(1.0 - exp(-RAIN_SIGMA * x.rho * v)) : quant_alpha(1.0 - exp(-SIGMA_VIEW * x.rho * v * 0.75));
    if (alpha <= 0.0) {
        return vec3(0.0);
    }
    vec3 L = LightDirFlash.xyz;
    vec3 lightCol = LightColorRim.rgb;
    vec3 skyAmbient = (0.55 * SkyZenith.rgb + 0.45 * SkyHorizon.rgb) * 0.85;
    float lf = rain ? max(v * 0.5, 8.0) : max(3.0 * v, 20.0);
    float tauS = 0.0;
    float tauU = 0.0;
    for (int ray = rain ? 1 : 0; ray < 2; ray++) {
        bool key = ray == 0;
        float tau = tau_along(c, key ? L : vec3(0.0, 1.0, 0.0), lf, key ? 26 : 20);
        if (key) {
            tauS = tau;
        } else {
            tauU = tau;
        }
    }
    float tUp = 1.0 / (1.0 + 0.18 * tauU);
    float up = max(0.0, L.y);
    vec3 col;
    if (rain) {
        col = RAIN_COLOUR * (skyAmbient + lightCol * up * 0.35) * (0.25 + 0.75 * tUp);
    } else {
        float cosT = dot(dir, L);
        float hg = 0.62 * hg_norm(cosT, 0.62) + 0.38 * hg_norm(cosT, -0.22);
        float single = exp(-tauS) * hg;
        float leak = (0.50 * exp(-0.22 * tauS) + 0.12 / (1.0 + 0.10 * tauS)) * (0.8 + 0.2 * min(hg, 2.0));
        vec3 n = vec3(x.axis == 0 ? x.face : 0.0, x.axis == 1 ? x.face : 0.0, x.axis == 2 ? x.face : 0.0);
        float ndl = dot(n, L);
        float faceL = 0.50 + 0.50 * max(0.0, ndl);
        float ny = n.y;
        float faceA = ny > 0.0 ? 1.0 : (ny < 0.0 ? 0.70 : (n.x != 0.0 ? 0.90 : 0.80));
        float open = ny > 0.0 ? 1.0 : (ny < 0.0 ? 0.25 : 0.75);
        vec3 direct = lightCol * single * faceL;
        vec3 diffuseLight = lightCol * leak * (0.8 + 0.2 * faceA);
        vec3 sky = skyAmbient * open * faceA * (0.35 + 0.65 * tUp);
        vec3 groundIrr = (lightCol * up * 0.75 * (1.0 - 0.85 * Slab.w) + skyAmbient) * GROUND_ALBEDO;
        vec3 bounce = groundIrr * (ny < 0.0 ? 0.55 : 0.15);
        col = 0.96 * (direct + diffuseLight + sky + bounce);
    }
    vec3 off = c - CameraPos.xyz;
    float haze = cloud_haze(off, length(off));
    col = col * (1.0 - haze) + skyHere * haze;
    return cloud_band(col, TimeStyle.z);
}

// The haze's optical depth along a sight line (cloud_haze before its exponent and steps).
float haze_tau(float offsetY, float distance) {
    float H = max(HazeParams.y, 1.0);
    float y0 = HazeParams.z - HazeParams.w;
    float y1 = y0 + offsetY;
    float dy = y1 - y0;
    float rho0 = exp(-max(y0, 0.0) / H);
    float meanRho = abs(dy) < 1.0 ? rho0 : H * (exp(-max(y0, 0.0) / H) - exp(-max(y1, 0.0) / H)) / dy;
    return distance * meanRho * HazeParams.x;
}

// The reference's crepuscular air light, 12 samples (SoftMarchReference.airLight): the gain on the key-light colour.
float air_light(vec3 dir, float tEnd) {
    if (SkyZenith.a < 0.5 || LightDirFlash.y < 0.0) {
        return 0.0;
    }
    float phase = hg_norm(dot(dir, LightDirFlash.xyz), 0.76);
    if (phase < 0.6) {
        return 0.0;
    }
    float end = min(tEnd, AIR_RANGE);
    if (dir.y < 0.0) {
        // Only above the ground reference (SoftMarchReference.airLight): the march does not know the terrain.
        end = min(end, max(0.0, (HazeParams.w - CameraPos.y) / dir.y));
    }
    float H = max(HazeParams.y, 1.0);
    float sum = 0.0;
    float total = 0.0;
    float prev = 0.0;
    for (int i = 0; i < AIR_SAMPLES; i++) {
        float t = end * pow((float(i) + 0.5) / float(AIR_SAMPLES), 1.7);
        float t2 = end * pow((float(i) + 1.0) / float(AIR_SAMPLES), 1.7);
        float ds = t2 - prev;
        prev = t2;
        vec3 x = CameraPos.xyz + dir * t;
        float beta = HazeParams.x * exp(-max(0.0, x.y - HazeParams.w) / H);
        float trans = exp(-haze_tau(dir.y * t, t));
        float vis = exp(-tau_along(x, LightDirFlash.xyz, AIR_FOOTPRINT, AIR_LIGHT_STEPS));
        sum += beta * trans * vis * ds;
        total += beta * trans * ds;
    }
    if (!(total > 0.0)) {
        return 0.0;
    }
    float lit = floor(sum / total * 4.0 + 0.5) / 4.0;
    return 0.24 * phase * total * lit;
}

// The decks' density alone (SoftMarchReference.deckOnly): both slabs, the window fade and the density scale.
float deck_shape_at(vec3 p, float v, out float coverage) {
    if (p.y < Slab.y || p.y > Slab.z) {
        coverage = 0.0;
        return 0.0;
    }
    vec4 low;
    vec4 mid;
    float edge;
    layer_slabs(p.xz, low, mid, edge);
    return deck_shape(low, mid, edge, p, v, coverage) * DriftAndTier.w;
}

// A ray that ran out of steps inside a deck's band finishes with the deck (SoftMarchReference.capFill): the walk goes on
// for at most CAP_FILL_PROBES voxels reading the decks alone, and stops at the first voxel with deck density, or at the
// deck's body. The march shades that voxel and finishes only the remaining covered share. False in no deck's band.
bool cap_fill(float t, vec3 o, vec3 oL, vec3 anchor, vec3 dir, float t1, out Voxel x, out float tq, out float fillCoverage) {
    x = Voxel(vec3(0.0), 0.0, 0.0, 1, 0.0);
    tq = t;
    float py = o.y + dir.y * t;
    vec4 low;
    vec4 mid;
    float edge;
    layer_slabs(o.xz + dir.xz * t, low, mid, edge);
    float target = -1e30;
    fillCoverage = 0.0;
    bool found = false;
    for (int k = 1; k >= 0; k--) {
        vec4 slab = k == 1 ? mid : low;
        if (slab.a != 2.0 || !(edge > 0.0) || py < slab.r - 40.0 || py > slab.g + 12.0) {
            continue;
        }
        float weight = clamp(slab.b, 0.0, 1.0) * edge;
        if (!(weight > 0.0) || weight < fillCoverage) continue;
        fillCoverage = weight;
        float body = min(slab.r + 11.0, (slab.r + slab.g) / 2.0);
        target = dir.y > 1e-6 ? max(py, body) : (dir.y < -1e-6 ? min(py, max(body, slab.g - 4.0)) : py);
        found = true;
    }
    if (!found) {
        return false;
    }
    int axis = entry_axis(t, voxel_size(t), oL, dir);
    float tt = t;
    vec4 last = vec4(0.0);
    for (int n = 0; n < CAP_FILL_PROBES; n++) {
        if (!(tt < min(MAX_DIST, t1))) {
            break;
        }
        float v = voxel_size(tt);
        float vy = v * 0.5;
        float eps = 1e-4 * v;
        vec3 q = oL + dir * (tt + eps);
        float ix = floor(q.x / v);
        float iy = floor(q.y / vy);
        float iz = floor(q.z / v);
        if (last.w == v && last.x == ix && last.y == iy && last.z == iz) {
            if (axis == 0) {
                ix += dir.x > 0.0 ? 1.0 : -1.0;
            } else if (axis == 1) {
                iy += dir.y > 0.0 ? 1.0 : -1.0;
            } else {
                iz += dir.z > 0.0 ? 1.0 : -1.0;
            }
        }
        last = vec4(ix, iy, iz, v);
        vec3 cen = anchor + vec3((ix + 0.5) * v, (iy + 0.5) * vy, (iz + 0.5) * v);
        float weight;
        float rho = deck_shape_at(cen, v, weight);
        if (rho > 0.01) {
            fillCoverage = weight;
            float faceSign = axis == 0 ? (dir.x > 0.0 ? -1.0 : 1.0) : (axis == 1 ? (dir.y > 0.0 ? -1.0 : 1.0) : (dir.z > 0.0 ? -1.0 : 1.0));
            x = Voxel(cen, v, max(0.45, rho), axis, faceSign);
            tq = tt;
            return true;
        }
        float tx = dir.x > 0.0 ? ((ix + 1.0) * v - oL.x) / dir.x : (dir.x < 0.0 ? (ix * v - oL.x) / dir.x : 1e30);
        float ty = dir.y > 0.0 ? ((iy + 1.0) * vy - oL.y) / dir.y : (dir.y < 0.0 ? (iy * vy - oL.y) / dir.y : 1e30);
        float tz = dir.z > 0.0 ? ((iz + 1.0) * v - oL.z) / dir.z : (dir.z < 0.0 ? (iz * v - oL.z) / dir.z : 1e30);
        float tExit = min(tx, min(ty, tz));
        axis = tExit == tx ? 0 : (tExit == ty ? 1 : 2);
        tt = max(tExit, tt + eps);
    }
    tq = abs(dir.y) > 1e-6 ? t + (target - py) / dir.y : t;
    float v = voxel_size(tq);
    vec3 qp = o + dir * tq;
    float weight;
    float rho = deck_shape_at(qp, v, weight);
    // The projected body can be hundreds of blocks from the column that exhausted the walk.
    // Match the probes above. Never turn empty air into a lit face or borrow absent cover.
    if (!(rho > 0.01)) return false;
    fillCoverage = min(fillCoverage, weight);
    x = Voxel(qp, v, max(0.45, rho * weight), 1, dir.y > 0.0 ? -1.0 : 1.0);
    return true;
}

// ------------------------------------------------------------------------------------------ the march ---

void main() {
    vec4 far = InvViewProj * vec4(texCoord * 2.0 - 1.0, 0.0, 1.0);
    vec3 dir = normalize(far.xyz / far.w);
    vec3 o = CameraPos.xyz;
    float lo = Slab.x;
    float hi = Slab.z;
    float t0;
    float t1;
    if (dir.y > 1e-6) {
        t0 = max(0.0, (lo - o.y) / dir.y);
        t1 = (hi - o.y) / dir.y;
    } else if (dir.y < -1e-6) {
        t0 = max(0.0, (hi - o.y) / dir.y);
        t1 = (lo - o.y) / dir.y;
    } else {
        if (o.y < lo || o.y > hi) {
            outColor = vec4(0.0);
            outHit = vec4(0.0, 0.0, 0.0, 1.0);
            return;
        }
        t0 = 0.0;
        t1 = MAX_DIST;
    }
    t1 = min(t1, MAX_DIST);
    // The cloud distance fade (CloudDistanceFade.java): no cloud past the fade end horizontally, so the ray stops there and
    // far cloud costs nothing. Inside it each voxel's opacity is scaled by the same law (fadeAt below).
    float rayHorizontal = length(dir.xz);
    float fadeEnd = TimeStyle.w;
    if (fadeEnd > 0.0 && rayHorizontal > 1e-5) {
        t1 = min(t1, fadeEnd / rayHorizontal);
    }
    if (t1 <= t0) {
        outColor = vec4(0.0);
        outHit = vec4(0.0, 0.0, 0.0, 1.0);
        return;
    }
    vec3 skyHere = sky_colour(dir);
    float T = 1.0;
    // Keep range-faded opacity for the sky. Returning it to T lets deeper voxels fill it in again.
    float faded = 0.0;
    float t = t0;
    int axis = abs(dir.y) > 1e-6 ? 1 : 0;
    // The voxel walk runs in the camera-local frame: in 32-bit floats a walk on raw world coordinates revisits the same
    // voxel (and applies its opacity twice) once the camera is a few thousand blocks from the origin. AnchorPos is a
    // multiple of the largest voxel (128 wide, 64 high), so the grid stays world-aligned; q, the indices and the exit
    // distances come from oL only, and the world-space centre (anchor + local centre) is used for density and shading.
    vec3 anchor = AnchorPos.xyz;
    vec3 oL = CameraLocal.xyz;
    vec4 last = vec4(0.0);  // the previous step's voxel (ix, iy, iz) and its width; w 0: no previous step yet
    int steps = 0;
    int cap = min(int(CameraPos.w), MARCH_LOOP_LIMIT);
    vec3 acc = vec3(0.0);
    float hit = 0.0;
    // Accumulate only visible cloud coverage, excluding rain and the far fade.
    float cloudAlpha = 0.0, opaqueDepth = 0.0;
    bool game = game_mode();
    bool rain = effect_on(1);
    // Game mode: where along the ray storms and rain can be; elsewhere neither is evaluated.
    vec2 tower = vec2(0.0, 1e30);
    vec2 shaft = vec2(1e30, -1e30);
    vec2 anvil = vec2(1e30, -1e30);
    float stormWalk = 0.0;
    if (game) {
        storm_envelope(o, dir, tower, shaft, anvil);
        stormWalk = storm_walk();
    }
    // One pass more than the step limit, so a ray that shades on its every step still finishes a capped deck.
    for (int i = 0; i <= MARCH_LOOP_LIMIT; i++) {
        // Walk to the next voxel that shows, then shade it below. Cloud, rain and a capped deck share that one call, so the
        // light rays are in the shader once (see the note at the top).
        int kind = NOTHING;
        Voxel x = Voxel(vec3(0.0), 0.0, 0.0, 1, 0.0);
        float v = 0.0;
        float share = 0.0;
        float fadeAt = 0.0;
        float tHere = t;
        float tExit = t;
        while (kind == NOTHING && t < t1 && T > 0.015 && steps < cap) {
            steps++;
            tHere = t;
            v = game ? walk_width(t, o, dir, tower, shaft, anvil, stormWalk) : voxel_size(t);
            float vy = v * 0.5;
            float eps = 1e-4 * v;
            vec3 q = oL + dir * (t + eps);
            float ix = floor(q.x / v);
            float iy = floor(q.y / vy);
            float iz = floor(q.z / v);
            if (last.w == v && last.x == ix && last.y == iy && last.z == iz) {
                // The nudge past the boundary rounded back into the voxel just left (a ray nearly parallel to the
                // boundary's axis, in 32-bit floats even in the local frame): step across the boundary the last step exited
                // through instead of shading the same voxel twice.
                if (axis == 0) {
                    ix += dir.x > 0.0 ? 1.0 : -1.0;
                } else if (axis == 1) {
                    iy += dir.y > 0.0 ? 1.0 : -1.0;
                } else {
                    iz += dir.z > 0.0 ? 1.0 : -1.0;
                }
            }
            last = vec4(ix, iy, iz, v);
            vec3 cen = anchor + vec3((ix + 0.5) * v, (iy + 0.5) * vy, (iz + 0.5) * v);
            float tx = dir.x > 0.0 ? ((ix + 1.0) * v - oL.x) / dir.x : (dir.x < 0.0 ? (ix * v - oL.x) / dir.x : 1e30);
            float ty = dir.y > 0.0 ? ((iy + 1.0) * vy - oL.y) / dir.y : (dir.y < 0.0 ? (iy * vy - oL.y) / dir.y : 1e30);
            float tz = dir.z > 0.0 ? ((iz + 1.0) * v - oL.z) / dir.z : (dir.z < 0.0 ? (iz * v - oL.z) / dir.z : 1e30);
            tExit = min(tx, min(ty, tz));
            int exitAxis = tExit == tx ? 0 : (tExit == ty ? 1 : 2);
            float faceSign = axis == 0 ? (dir.x > 0.0 ? -1.0 : 1.0) : (axis == 1 ? (dir.y > 0.0 ? -1.0 : 1.0) : (dir.z > 0.0 ? -1.0 : 1.0));
            bool inStorm = in_storm(t, tower, shaft, anvil);
            // The distance fade at the middle of the ray's stay in this voxel (smooth along the ray, never stepped by the voxel width).
            fadeAt = cloud_distance_fade(0.5 * (t + min(tExit, t1)) * rayHorizontal);
            float objWidth;
            vec3 objCentre;
            float coverage;
            float rho = view_density(cen, v, inStorm, objWidth, objCentre, coverage);
            share = visible_share(T, coverage);
            if (rho > 0.01 && share > 0.0) {
                // The object's voxel: its centre and width light and haze it, and its opacity is shared out over the walk
                // voxels inside it (CR18 fix round 1: one object, one voxel size).
                kind = CLOUD;
                x = Voxel(objCentre, objWidth, rho, axis, faceSign);
            } else if (rain && inStorm) {
                float rr = rain_density(cen, v) * DriftAndTier.w * fadeAt;
                if (rr > 0.01) {
                    kind = RAIN;
                    x = Voxel(cen, v, rr, axis, faceSign);
                }
            }
            if (game && !(rho > 0.01)) {
                // Both jumps cross only empty air of the cumulus and the decks from t; the farther one wins. Outside the storm
                // envelope the jump stops where it begins; inside it, short of the nearest storm part (storm_skip).
                float tSkip = max(skip_to(t, v, o, dir, t1), band_skip(t, v, o, dir, t1));
                if (!inStorm) {
                    tSkip = storm_clamp(t, tSkip, tower, shaft, anvil);
                } else if (tSkip > t + 2.0 * v) {
                    tSkip = min(tSkip, storm_skip(t, v, o, dir, rain));
                }
                if (tSkip > t + 2.0 * v) {
                    // Every voxel before tSkip has no density at its centre: jump, then enter the voxel holding tSkip
                    // through the face the ray crossed last.
                    t = tSkip;
                    axis = entry_axis(t, walk_width(t, o, dir, tower, shaft, anvil, stormWalk), oL, dir);
                    last = vec4(0.0);
                    continue;
                }
            }
            axis = exitAxis;
            t = max(tExit, t + eps);
        }
        if (kind == NOTHING && game && steps >= cap && t < t1 && T > 0.015) {
            if (cap_fill(t, o, oL, anchor, dir, t1, x, tHere, share)) {
                kind = CAPPED_DECK;
            }
        }
        if (kind == NOTHING) {
            break;
        }
        float a;
        vec3 c = shade(kind == RAIN, x, dir, skyHere, a);
        if (kind == CAPPED_DECK) {
            // The distance fade at the fill point: the deck finishes the ray only as strongly as it shows there.
            float f = a > 0.0 ? visible_share(T, share) * cloud_distance_fade(tHere * rayHorizontal) : 0.0;
            if (f > 0.0) {
                acc += T * f * c;
                if (hit == 0.0 && f >= 0.99) {
                    hit = tHere;
                }
                T *= 1.0 - f;
            }
            break;
        }
        if (kind == CLOUD) {
            a = sub_alpha(a, v, x.width) * share;
        }
        if (a > 0.0) {
            float visible = kind == CLOUD ? a * fadeAt : a;
            if (kind == CLOUD) {
                faded += T * (a - visible);
                cloudAlpha += T * visible;
                if (cloudAlpha >= 0.985) opaqueDepth = min(tExit, t1);
                if (hit == 0.0 && visible >= 0.99) {
                    hit = tHere;
                }
            }
            acc += T * visible * c;
            T *= 1.0 - a;
        }
    }
    if (effect_on(2)) {
        acc += air_light(dir, hit > 0.0 ? hit : AIR_RANGE) * LightColorRim.rgb;
    }
    outColor = vec4(cloud_encode(acc), max(0.0, 1.0 - T - faded));
    // The walk can reach its 1.5% transmission cutoff without one opaque voxel.
    // In that case sort at the cutoff instead of the far plane.
    if (game && hit == 0.0) hit = opaqueDepth;
    outHit = vec4(hit, 0.0, 0.0, 1.0);
}
