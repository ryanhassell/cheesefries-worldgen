package org.realisticworldgen.client.clouds.style.a;

import org.realisticworldgen.client.clouds.CloudPalette;
import org.realisticworldgen.client.clouds.FaceLightTerms;
import org.realisticworldgen.client.clouds.CumulusInstance;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Style A, "Vanilla, evolved" (CLOUD-RENDERER.md 2.2, task CR11): the mesher that turns the shared cloud envelopes into
 * cached quads. It is pure Java: the render thread never sees it, and the worker builds meshes from an immutable
 * {@link Scene}.
 *
 * <p>The pieces, in the order they run:
 * <ol>
 *   <li>{@link StyleAEnvelope} evaluates each object per cell column into solid spans of layers (the cumulus domes, the
 *       storm's tiers, turrets, anvil and shelf, the deck's lumps), from {@code CumulusInstance}, {@code StormVolume},
 *       {@code RainShaft} and {@code DeckField}.</li>
 *   <li>{@link Scene#mesh} emits the exposed faces of every column whose cell centre lies in the requested rectangle. Side
 *       faces merge vertically while their colour is equal. Tops and bottoms are collected per plane and merged 2D by
 *       {@link StyleAGreedyMerge}.</li>
 *   <li>Each face is shaded once: vanilla's face factor, a transmittance quantised to eight levels, a wrapped diffuse term,
 *       a forward-scatter rim toward the key light, an occlusion quantised to ten levels, and channels snapped to multiples
 *       of four.</li>
 * </ol>
 *
 * <p>Cell levels follow style A's table: a cell of {@code 12 · 2^n} blocks and a layer of {@code min(32, 4 · 2^n)} blocks,
 * with {@code n} the smallest level whose cell is at least 4.4 pixels at the object's nearest point (2.2 km per level).
 * Storms use one level coarser. The far-storm display factor {@code E(d)} is not applied here: a storm is meshed at true
 * scale, and the renderer stretches it in its model matrix, so shadows and gameplay read the same geometry.
 *
 * <p>Pure: it imports only {@code java.*} and the shared cloud classes.
 */
public final class StyleAMesher {
    /** Vanilla direction numbers of the six faces (as {@code PackedFace} and {@code CloudPalette} use them). */
    public static final int FACE_DOWN = CloudPalette.FACE_DOWN;
    public static final int FACE_UP = CloudPalette.FACE_UP;
    public static final int FACE_NORTH = CloudPalette.FACE_NORTH;
    public static final int FACE_SOUTH = CloudPalette.FACE_SOUTH;
    public static final int FACE_WEST = CloudPalette.FACE_WEST;
    public static final int FACE_EAST = CloudPalette.FACE_EAST;

    /** Distance at which the 12-block cell is 4.4 pixels on a 1080-line, 70-degree screen: the level 0 range. */
    public static final double LOD0_RANGE = 2200;

    /** The sun elevation step, degrees, of the baked transmittance direction (CLOUD-MAP.md 2.7). */
    public static final double LIGHT_STEP_DEG = 4;

    /**
     * The sun elevation in 4-degree steps (the last step before the zenith or the nadir is 4 degrees wide and lands exactly
     * on 90, so noon keeps the sun straight up).
     */
    public static double steppedElevation(double elevationDeg) {
        if (elevationDeg >= 90 - LIGHT_STEP_DEG / 2) {
            return 90;
        }
        if (elevationDeg <= -90 + LIGHT_STEP_DEG / 2) {
            return -90;
        }
        return LIGHT_STEP_DEG * Math.rint(elevationDeg / LIGHT_STEP_DEG);
    }

    /** Storm cells sit this far (as a fraction of their radius) from their centre for the level of detail. */
    static final double STORM_LOD_CENTRE_FRACTION = 0.25;

    /** Bucket size of the occupancy index, in blocks. */
    static final double BUCKET = 256;

    /** Face normals in direction order: down, up, north, south, west, east. */
    static final double[][] NORMALS = {{0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}};

    /** Vanilla's per-face colour factor (CloudPalette), by direction. */
    private static final double[] FACE = {0.70, 1.00, 0.80, 0.80, 0.90, 0.90};

    private StyleAMesher() {}

    /** The level of detail for an object whose nearest point is {@code distance} blocks away, 0 to {@link StyleAEnvelope#MAX_LOD}. */
    public static int lod(double distance) {
        if (!(distance > LOD0_RANGE)) {
            return 0;
        }
        double level = Math.ceil(Math.log(distance / LOD0_RANGE) / Math.log(2));
        return (int) Math.min(StyleAEnvelope.MAX_LOD, level);
    }

    /** Cell size of level {@code lod} in blocks: {@code 12 · 2^lod}. */
    public static double cellSize(int lod) {
        return 12.0 * (1 << clampLod(lod));
    }

    /** Layer height of level {@code lod} in blocks: {@code min(32, 4 · 2^lod)}. */
    public static double layerSize(int lod) {
        return Math.min(32, 4.0 * (1 << clampLod(lod)));
    }

    private static int clampLod(int lod) {
        return Math.max(0, Math.min(StyleAEnvelope.MAX_LOD, lod));
    }

    /** The cumulus level for a cumulus instance seen from the camera (nearest point of its footprint and slab). */
    public static int cumulusLod(CumulusInstance c, double camX, double camY, double camZ) {
        double dh = Math.max(0, Math.hypot(c.x() - camX, c.z() - camZ) - c.radius());
        double top = c.baseY() + c.depth();
        double dv = Math.max(0, Math.max(c.baseY() - camY, camY - top));
        return lod(Math.hypot(dh, dv));
    }

    /**
     * The cumulus-level input for a storm: the level of its centre distance less a quarter radius. The storm envelope then
     * adds its one coarser level.
     */
    public static int stormCumulusLod(double centreX, double centreZ, double radius, double camX, double camZ) {
        double d = Math.hypot(centreX - camX, centreZ - camZ);
        return lod(Math.max(0, d - STORM_LOD_CENTRE_FRACTION * Math.max(0, radius)));
    }

    /** The level for a deck tile: the nearest point of its rectangle, with the vertical gap to the eye. */
    public static int deckLod(double minX, double minZ, double maxX, double maxZ, double baseY, double topY, double camX,
                              double camY, double camZ) {
        double nx = Math.max(minX, Math.min(maxX, camX)), nz = Math.max(minZ, Math.min(maxZ, camZ));
        double dh = Math.hypot(nx - camX, nz - camZ);
        double dv = Math.max(0, Math.max(baseY - camY, camY - topY));
        return lod(Math.hypot(dh, dv));
    }

    /**
     * The frame's light: the unit direction toward the key light (the sun by day, the moon by night; CM-6: at the 4-degree
     * elevation step, because the transmittance toward it is baked), the palette's light colours and the camera. CM-6: the
     * bake reads only the direction; the colours and the camera are kept for the callers and tests, and never reach a face
     * word (the vertex shader composes the colours from the frame uniform every frame). Built once per rebuild.
     * {@code styleB}: the faces are drawn in a style B frame (far tiles of the puffy style). B's palette already holds the
     * face brightness (top, side and bottom colours), so the ambient byte then carries the occlusion alone, as B's own
     * voxel faces do (a = 1); in a style A frame it carries vanilla's face factor times the occlusion.
     */
    public record Frame(double keyX, double keyY, double keyZ, CloudPalette.Light light,
                        double camX, double camY, double camZ, boolean styleB) {

        /** A style A frame (the faces carry vanilla's face factor). */
        public Frame(double keyX, double keyY, double keyZ, CloudPalette.Light light, double camX, double camY, double camZ) {
            this(keyX, keyY, keyZ, light, camX, camY, camZ, false);
        }

        /** The same frame for the far tiles of a style B frame: see {@link #styleB}. */
        public Frame forStyleB() {
            return new Frame(keyX, keyY, keyZ, light, camX, camY, camZ, true);
        }

        /**
         * The frame at a day time in ticks and a local rain fraction, with the camera at (camX, camY, camZ). The sun rises
         * in +X, passes the zenith at noon and sets in −X, with no tilt (scenes.md). The moon is opposite it; the key light
         * switches from sun to moon at the horizon.
         */
        public static Frame at(double dayTick, double rain, double camX, double camY, double camZ) {
            double t = Double.isFinite(dayTick) ? dayTick : 6000;
            double elevation = CloudPalette.sunElevationDeg(t);
            double sky = CloudPalette.skyLightFactor(t);
            double r = Double.isNaN(rain) ? 0 : Math.max(0, Math.min(1, rain));
            CloudPalette.Light light = CloudPalette.light(elevation, sky, r);
            // Wrap to [-12000, 12000) with one exact remainder, so huge finite ticks cost nothing.
            double delta = (t - 6000 + 12000) % 24000;
            if (delta < 0) {
                delta += 24000;
            }
            delta -= 12000;
            double sign = delta <= 0 ? 1 : -1;
            // CM-6: the transmittance toward the key light is baked, so the direction it is marched along is the sun's
            // elevation in 4-degree steps; builds inside one step are identical, and a step is the only thing that re-bakes.
            double stepped = steppedElevation(elevation);
            double rad = Math.toRadians(stepped);
            double sx = sign * Math.cos(rad), sy = Math.sin(rad);
            if (stepped < 0) {
                sx = -sx;
                sy = -sy;
            }
            double len = Math.hypot(sx, sy);
            if (len > 0) {
                sx /= len;
                sy /= len;
            }
            return new Frame(sx, sy, 0, light, finiteOrZero(camX), finiteOrZero(camY), finiteOrZero(camZ), false);
        }

        /**
         * The light step of a day time: the key-light direction the bake uses changes only when this value does (its sign is
         * the side of the sky, its magnitude the stepped elevation plus one). A tile baked at another step is stale.
         *
         * <p>DEFERRED (CM-6 review, for the CM-3 brief): the design's lazy re-bake (at most one tile per frame whose baked
         * step differs) is not built; nothing calls this outside the tests. A new step is picked up today by the next ordinary
         * timer rebuild of a tile, so a tile can show the old step's transmittance until then. The colour jump of one step
         * on a re-bake is measured in {@code StyleAMesherRealWordsTests}: up to about 57/255 on a face (mean 1.2/255), not 2/255.
         */
        public static int lightStep(double dayTick) {
            double t = Double.isFinite(dayTick) ? dayTick : 6000;
            double delta = (t - 6000 + 12000) % 24000;
            if (delta < 0) {
                delta += 24000;
            }
            delta -= 12000;
            int step = (int) Math.round(steppedElevation(CloudPalette.sunElevationDeg(t))) + 100;
            return delta <= 0 ? step : -step;
        }

        private static double finiteOrZero(double v) {
            return Double.isFinite(v) ? v : 0;
        }
    }

    /** Key of one flat plane: a direction, a level and the plane's height. */
    private record PlaneKey(int direction, int lod, long yBits) {}

    /**
     * The shared occupancy and envelope set of one snapshot, built once and then read-only. {@link #mesh} builds one tile
     * and may be called from any thread once the scene is built.
     */
    public static final class Scene {
        private final List<StyleAEnvelope> envelopes;
        private final Frame frame;
        private final Map<Long, List<StyleAEnvelope>> buckets;
        private final double minBase, maxTop;

        /** Builds the scene. Null envelopes (refused inputs) are skipped. */
        public Scene(Collection<StyleAEnvelope> envelopes, Frame frame) {
            this.frame = frame;
            ArrayList<StyleAEnvelope> list = new ArrayList<>();
            HashMap<Long, List<StyleAEnvelope>> index = new HashMap<>();
            double base = Double.POSITIVE_INFINITY, top = Double.NEGATIVE_INFINITY;
            for (StyleAEnvelope e : envelopes) {
                if (e == null) {
                    continue;
                }
                list.add(e);
                base = Math.min(base, e.originY());
                top = Math.max(top, e.topY());
                long bx0 = (long) Math.floor(e.minX() / BUCKET), bx1 = (long) Math.floor(e.maxX() / BUCKET);
                long bz0 = (long) Math.floor(e.minZ() / BUCKET), bz1 = (long) Math.floor(e.maxZ() / BUCKET);
                for (long bx = bx0; bx <= bx1; bx++) {
                    for (long bz = bz0; bz <= bz1; bz++) {
                        index.computeIfAbsent(StyleAGreedyMerge.pack(bx, bz), q -> new ArrayList<>()).add(e);
                    }
                }
            }
            this.envelopes = List.copyOf(list);
            this.buckets = index;
            this.minBase = base;
            this.maxTop = top;
        }

        /** Number of envelopes in the scene. */
        public int size() {
            return envelopes.size();
        }

        /** The frame this scene was built with. */
        public Frame frame() {
            return frame;
        }

        /**
         * The quads of the columns whose cell centres lie in {@code [x0, x1) × [z0, z1)}, in world blocks. Tiles that
         * partition a rectangle partition its exposed faces exactly, because every column belongs to one tile.
         */
        public StyleAMesh mesh(double x0, double z0, double x1, double z1) {
            return mesh(x0, z0, x1, z1, kind -> true);
        }

        /**
         * As {@link #mesh(double, double, double, double)}, emitting only the envelopes whose {@link StyleAEnvelope#kind()}
         * {@code kinds} accepts. Every envelope still shades the light (CR12 meshes a tile's cumulus and its decks as two
         * parts of one scene).
         */
        public StyleAMesh mesh(double x0, double z0, double x1, double z1, java.util.function.IntPredicate kinds) {
            StyleAMesh.Stats st = new StyleAMesh.Stats();
            if (!(x1 > x0 && z1 > z0)) {
                return StyleAMesh.empty(st);
            }
            StyleAMesh.Builder out = new StyleAMesh.Builder();
            LinkedHashMap<PlaneKey, StyleAGreedyMerge.Plane> planes = new LinkedHashMap<>();
            for (StyleAEnvelope env : envelopes) {
                if (!(env.maxX() > x0 && env.minX() < x1 && env.maxZ() > z0 && env.minZ() < z1)) {
                    continue;
                }
                if (kinds != null && !kinds.test(env.kind())) {
                    continue;
                }
                st.envelopes++;
                emitEnvelope(env, x0, z0, x1, z1, out, planes, st);
            }
            for (Map.Entry<PlaneKey, StyleAGreedyMerge.Plane> entry : planes.entrySet()) {
                PlaneKey key = entry.getKey();
                double cell = cellSize(key.lod()), y = Double.longBitsToDouble(key.yBits());
                StyleAGreedyMerge.merge(entry.getValue(), (i0, k0, w, h, rgb) -> {
                    double ax = i0 * cell, bx = (i0 + w) * cell, az = k0 * cell, bz = (k0 + h) * cell;
                    if (key.direction() == FACE_UP) {
                        out.quad(FACE_UP, rgb, key.lod(), ax, y, bz, bx, y, bz, bx, y, az, ax, y, az);
                    } else {
                        out.quad(FACE_DOWN, rgb, key.lod(), ax, y, az, bx, y, az, bx, y, bz, ax, y, bz);
                    }
                });
            }
            st.quads = out.count();
            return out.build(st);
        }

        private void emitEnvelope(StyleAEnvelope env, double x0, double z0, double x1, double z1, StyleAMesh.Builder out,
                                  LinkedHashMap<PlaneKey, StyleAGreedyMerge.Plane> planes, StyleAMesh.Stats st) {
            double cell = env.cellSize(), layer = env.layerSize();
            // Light march setup, as the preview's: the ray leaves the cell by its nearest face, then steps.
            double lx = frame.keyX(), ly = frame.keyY(), lz = frame.keyZ();
            double exit = Math.min(Math.abs(lx) > 1e-9 ? cell * 0.5 / Math.abs(lx) : 1e9,
                    Math.min(Math.abs(ly) > 1e-9 ? layer * 0.5 / Math.abs(ly) : 1e9,
                            Math.abs(lz) > 1e-9 ? cell * 0.5 / Math.abs(lz) : 1e9));
            double step = Math.max(3, Math.min(cell, layer * 2) * 0.5);
            double maxPath = env.maxPath + exit;
            double jit = cell * 0.25;
            long i0 = env.cellIndex(env.minX()), i1 = env.cellIndex(env.maxX());
            long k0 = env.cellIndex(env.minZ()), k1 = env.cellIndex(env.maxZ());
            for (long i = i0; i <= i1; i++) {
                double cxm = (i + 0.5) * cell;
                if (!(cxm >= x0 && cxm < x1)) {
                    continue;
                }
                for (long k = k0; k <= k1; k++) {
                    double czm = (k + 0.5) * cell;
                    if (!(czm >= z0 && czm < z1)) {
                        continue;
                    }
                    int[] s = env.spans(i, k);
                    if (s.length == 0) {
                        continue;
                    }
                    emitColumn(env, i, k, s, cxm, czm, cell, layer, exit, step, maxPath, jit, out, planes, st);
                }
            }
        }

        private void emitColumn(StyleAEnvelope env, long i, long k, int[] s, double cxm, double czm, double cell,
                                double layer, double exit, double step, double maxPath, double jit, StyleAMesh.Builder out,
                                LinkedHashMap<PlaneKey, StyleAGreedyMerge.Plane> planes, StyleAMesh.Stats st) {
            int[][] nb = {env.spans(i, k - 1), env.spans(i, k + 1), env.spans(i - 1, k), env.spans(i + 1, k)};
            double x0 = i * cell, x1 = x0 + cell, z0 = k * cell, z1 = z0 + cell;
            for (int j = 0; j < s.length; j += 2) {
                int lo = s[j], hi = s[j + 1], nL = hi - lo;
                st.cells += nL;
                // The light path of a layer is marched only when a face of that layer is emitted (the bottom, the top
                // and exposed sides): a deck's buried layers never need it. Same values as marching every layer.
                double[] path = new double[nL];
                java.util.Arrays.fill(path, Double.NaN);
                double[] above = new double[nL];
                double aboveSpans = 0;
                for (int jj = j + 2; jj < s.length; jj += 2) {
                    aboveSpans += (s[jj + 1] - s[jj]) * layer;
                }
                for (int l = 0; l < nL; l++) {
                    above[l] = (hi - (lo + l + 1)) * layer + aboveSpans;
                }
                double yb = env.originY() + lo * layer, yt = env.originY() + hi * layer;
                int cb = shade(FACE_DOWN, yb, above[0] + layer, path(path, 0, env, lo, cxm, czm, layer, jit, exit,
                        step, maxPath), env);
                addPlane(planes, FACE_DOWN, env.lod(), yb, i, k, cb, st);
                int ct = shade(FACE_UP, yt, aboveSpans, path(path, nL - 1, env, lo, cxm, czm, layer, jit, exit,
                        step, maxPath), env);
                addPlane(planes, FACE_UP, env.lod(), yt, i, k, ct, st);
                st.faces += 2;
                // Sides: a run of exposed layers with an equal colour is one quad.
                for (int d = 0; d < 4; d++) {
                    int faceId = d == 0 ? FACE_NORTH : d == 1 ? FACE_SOUTH : d == 2 ? FACE_WEST : FACE_EAST;
                    int blend = 0;
                    int runStart = -1, runColor = 0;
                    for (int l = 0; l <= nL; l++) {
                        boolean exposed = false;
                        int col = 0;
                        if (l < nL) {
                            int layerIdx = lo + l;
                            exposed = !covers(nb[d], layerIdx);
                            if (exposed) {
                                double yc = env.originY() + (layerIdx + 0.5) * layer;
                                col = shade(faceId, yc, above[l], path(path, l, env, lo, cxm, czm, layer, jit,
                                        exit, step, maxPath), env);
                                // The lower stair of a rounded rain bank faces the same shadow as the base.
                                if (l == 0 && !frame.styleB() && (env.kind() == StyleAEnvelope.KIND_STORM
                                        || env instanceof MapEnvelope deck && deck.rainBank && nL * layer > 48)) {
                                    blend = undersideBlend(lo, hi, nb[d], layer, cell);
                                }
                                if (blend > 0) col = shelteredSide(col, cb, blend);
                                st.faces++;
                            } else {
                                blend = 0; // A gap higher in the column is not part of this step.
                            }
                        }
                        if (runStart >= 0 && (!exposed || col != runColor)) {
                            double ya = env.originY() + (lo + runStart) * layer, yq = env.originY() + (lo + l) * layer;
                            side(out, d, x0, x1, z0, z1, ya, yq, faceId, runColor, env.lod());
                            runStart = -1;
                        }
                        if (exposed && runStart < 0) {
                            runStart = l;
                            runColor = col;
                        }
                    }
                }
            }
        }

        /** The light path of layer {@code l} of a span starting at layer {@code lo}, marched once and memoised in {@code path}. */
        private double path(double[] path, int l, StyleAEnvelope env, int lo, double cxm, double czm, double layer, double jit,
                             double exit, double step, double maxPath) {
            double p = path[l];
            if (!Double.isNaN(p)) {
                return p;
            }
            double yc = env.originY() + (lo + l + 0.5) * layer;
            // Four jittered rays per cell: smooth light across neighbouring columns, no stripes.
            double ps = 0;
            for (int ray = 0; ray < 4; ray++) {
                double ox = (ray & 1) == 0 ? -jit : jit, oz = (ray & 2) == 0 ? -jit : jit;
                ps += pathToLight(cxm + ox, yc, czm + oz, frame.keyX(), frame.keyY(), frame.keyZ(), exit, step, maxPath);
            }
            path[l] = ps * 0.25;
            return path[l];
        }

        private static void addPlane(LinkedHashMap<PlaneKey, StyleAGreedyMerge.Plane> planes, int direction, int lod, double y,
                                     long i, long k, int rgb, StyleAMesh.Stats st) {
            PlaneKey key = new PlaneKey(direction, lod, Double.doubleToLongBits(y));
            StyleAGreedyMerge.Plane plane = planes.computeIfAbsent(key, q -> new StyleAGreedyMerge.Plane());
            if (!plane.put(i, k, rgb)) {
                st.coincident++;
            }
        }

        /** Blocks of cloud crossed toward the key light from a point, up to {@code max}, sampled every {@code step}. */
        private double pathToLight(double x, double y, double z, double lx, double ly, double lz, double start, double step,
                                   double max) {
            double s = 0;
            for (double t = start + step * 0.5; t < max; t += step) {
                double px = x + lx * t, py = y + ly * t, pz = z + lz * t;
                if (py > maxTop || py < minBase - 1) {
                    break;
                }
                if (occupied(px, py, pz)) {
                    s += step;
                }
            }
            return s;
        }

        private boolean occupied(double x, double y, double z) {
            if (y < minBase || y > maxTop) {
                return false;
            }
            List<StyleAEnvelope> list = buckets.get(StyleAGreedyMerge.pack((long) Math.floor(x / BUCKET),
                    (long) Math.floor(z / BUCKET)));
            if (list == null) {
                return false;
            }
            for (StyleAEnvelope e : list) {
                if (e.occupied(x, y, z)) {
                    return true;
                }
            }
            return false;
        }

        /**
         * The light-independent terms of one face of a cell (CM-6; {@link FaceLightTerms}): the ambient coefficient (vanilla's
         * face factor times the occlusion, quantised to ten levels), the key coefficient (the transmittance toward the key
         * light, quantised to eight levels) and, for an underside, the bounce coefficient. The underside darkness scales the
         * first two. No camera, no day time, no rain and no colour reaches these bytes: the vertex shader composes them with
         * the frame uniform every frame.
         */
        private int shade(int face, double py, double depthAbove, double path, StyleAEnvelope o) {
            // A style B frame's palette already encodes the face brightness: do not bake vanilla's factor on top of it.
            double fv = frame.styleB() ? 1 : FACE[face];
            double occl;
            if (face == FACE_DOWN) {
                occl = quantise(baseOcclusion(depthAbove, o), shadeSteps(o));
            } else if (face == FACE_UP) {
                occl = 1;
            } else {
                double rel = StyleAEnvelope.clamp01((py - o.originY()) / Math.max(1, o.topY() - o.originY()));
                occl = quantise(sideOcclusion(rel, depthAbove, o), shadeSteps(o));
            }
            double t = quantise(Math.exp(-path / o.lambda), 8);
            if (face == FACE_DOWN) {
                // B has no bounce colour (the frame's is 0); its bottom colour is B's own underside.
                return frame.styleB() ? FaceLightTerms.pack(occl, t * o.bottomDark, 0)
                        : FaceLightTerms.pack(fv * occl * o.bottomDark, t * o.bottomDark, occl);
            }
            return FaceLightTerms.pack(fv * occl, t, 0);
        }

        private static void side(StyleAMesh.Builder out, int d, double x0, double x1, double z0, double z1, double ya,
                                 double yb, int faceId, int colour, int level) {
            switch (d) {
                case 0 -> out.quad(faceId, colour, level, x1, ya, z0, x0, ya, z0, x0, yb, z0, x1, yb, z0);   // north
                case 1 -> out.quad(faceId, colour, level, x0, ya, z1, x1, ya, z1, x1, yb, z1, x0, yb, z1);   // south
                case 2 -> out.quad(faceId, colour, level, x0, ya, z0, x0, ya, z1, x0, yb, z1, x0, yb, z0);   // west
                default -> out.quad(faceId, colour, level, x1, ya, z1, x1, ya, z0, x1, yb, z0, x1, yb, z1);  // east
            }
        }

        private static boolean covers(int[] s, long layerIdx) {
            for (int j = 0; j < s.length; j += 2) {
                if (layerIdx >= s[j] && layerIdx < s[j + 1]) {
                    return true;
                }
            }
            return false;
        }
    }

    // A short vertical step between overlapping storm columns belongs to the
    // sloping underside. An open flank or a detached anvil receives ordinary side light.
    private static int undersideBlend(int lo, int hi, int[] neighbour, double layer, double cell) {
        for (int i = 0; i < neighbour.length; i += 2) {
            if (neighbour[i + 1] <= lo) continue;
            int rise = neighbour[i] - lo;
            if (rise <= 0 || neighbour[i] >= hi) break;
            double slope = rise * layer / cell;
            // Leave at least 3/16 side light for relief. Steep walls approach open lighting.
            return (int) Math.round(208 / (1 + 0.5 * slope * slope));
        }
        return 0;
    }

    // Blend the existing light coefficients while retaining the side normal for the shader.
    private static int shelteredSide(int side, int bottom, int blend) {
        int keep = 256 - blend;
        int ambient = FaceLightTerms.ambientByte(side) * keep + FaceLightTerms.ambientByte(bottom) * blend;
        int key = FaceLightTerms.keyByte(side) * keep + FaceLightTerms.keyByte(bottom) * blend;
        int bounce = FaceLightTerms.bounceByte(bottom) * blend;
        return ((ambient + 128) >> 8) << 16 | ((key + 128) >> 8) << 8 | ((bounce + 128) >> 8);
    }

    /**
     * WX-8: the ambient fraction a bottom face keeps under {@code depthAbove} blocks of cloud, before quantising:
     * {@code floor + (1 - floor) exp(-(depthAbove - depthOffset) / ambScale)} with {@code floor = 1 - occlusion}. Strictly
     * falling with depth, with no saturation before about two scales.
     */
    static double baseOcclusion(double depthAbove, StyleAEnvelope o) {
        return baseOcclusion(depthAbove, o.depthOffset, o.ambScale, o.occlusion);
    }

    static double baseOcclusion(double depthAbove, double depthOffset, double ambScale, double occlusion) {
        return 1 - occlusion * (1 - Math.exp(-Math.max(0, depthAbove - depthOffset) / ambScale));
    }

    /**
     * The ambient fraction of a side face, before quantising: it darkens toward the object's base ({@code rel} is its
     * relative height, 0 at the origin and 1 at the top). Decks and storms (not fair cumulus) also take the base value of
     * their column over the lower third, so a deep cloud's lower flanks are as dark as its base.
     */
    static double sideOcclusion(double rel, double depthAbove, StyleAEnvelope o) {
        double generic = 1 - o.occlusion * 0.55 * Math.pow(1 - rel, 1.5);
        if (o.kind() == StyleAEnvelope.KIND_CUMULUS) {
            return generic;
        }
        double w = StyleAEnvelope.clamp01((1.0 / 3 - rel) * 3);
        return generic + (Math.min(generic, baseOcclusion(depthAbove, o)) - generic) * w;
    }

    /**
     * The occlusion levels of an object: ten as before for fair cumulus (their words are guarded), twenty for decks and storms,
     * whose floor is now low enough that ten levels would band a base (a 60-block deck would round 0.69 up to 0.7).
     */
    static int shadeSteps(StyleAEnvelope o) {
        return o.kind() == StyleAEnvelope.KIND_CUMULUS ? 10 : 20;
    }

    /** Quantises {@code v} in [0, 1] to {@code steps} levels, so neighbouring faces share exact colours. */
    static double quantise(double v, int steps) {
        return Math.round(StyleAEnvelope.clamp01(v) * steps) / (double) steps;
    }
}
