package org.realisticworldgen.client;

import org.realisticworldgen.atlas.MapCamera;
import org.realisticworldgen.atlas.MapProjection;
import org.realisticworldgen.atlas.MapRaster;
import org.realisticworldgen.fabric.AtmosphereMapPackets;
import org.realisticworldgen.planet.Vec3;

/** CPU-only satellite and radar overlay. Inputs are snapshots. No client or world lookups. */
public final class PlanetWeatherRaster {
    private PlanetWeatherRaster() {}

    /** Source-over into straight ARGB. Transparent destinations retain full source RGB. */
    public static void paint(int[] argb, int size, MapRaster.Camera cam, AtmosphereMapPackets.State sample) {
        paintSheet(argb, size, cam, sample);
    }

    static Sampler paintSheet(int[] argb, int size, MapRaster.Camera cam, AtmosphereMapPackets.State sample) {
        return paintSheet(argb, size, cam, sample, null);
    }

    static Sampler paintSheet(int[] argb, int size, MapRaster.Camera cam, AtmosphereMapPackets.State sample,
                              Sampler previous) {
        if (sample == null || cam == null || cam.surface() == null || size <= 0 || argb == null || size > argb.length / size
                || cam.side() <= 0 || !cam.surface().latitudeLongitude()) return null;
        if (cam.regional() ? !(cam.span() > 0) : !(cam.zoom() > 0)) return null;
        var field = new Field(cam, sample, size, previous);
        if (!field.empty) field.draw(argb, size, cam);
        return field;
    }

    // Only the cursor needs an object. The raster loop passes a constant null.
    static final class Reading {
        float low, high, rate = -1, snow;

        // Same liquid cutoffs as the packet encoder (96 and 160), expressed as snow mass.
        int phase() {
            if (snow > rate * (159 / 255f)) return AtmosphereMapPackets.SNOW;
            if (snow < rate * (95 / 255f)) return AtmosphereMapPackets.RAIN;
            return AtmosphereMapPackets.MIXED;
        }
    }

    interface Sampler {
        Reading inspect(MapRaster.Camera cam, double x, double z);
    }

    private static final class Field implements Sampler {
        final AtmosphereMapPackets.State packet;
        final int n, stride, frequency;
        final float fine, micro;
        final double twist, amplitude;
        final double cx, cz, scale;
        final boolean wrapX, wrapZ, wholeGlobe, tiled;
        float northLow, northHigh, southLow, southHigh;
        final float[] data;
        boolean empty = true;

        Field(MapRaster.Camera cam, AtmosphereMapPackets.State s, int size, Sampler previous) {
            packet = s;
            n = s.grid();
            stride = n + 4;
            wrapX = cam.surface().wrapsX();
            wrapZ = cam.surface().wrapsZ();
            cx = s.centerX() / (double) cam.side();
            cz = s.centerZ() / (double) cam.side();
            scale = n * (double) cam.side() / s.span();
            // Tune detail to the footprint of a texel. Unresolved octaves
            // shimmer and fracture a continuous sheet when viewed from orbit.
            frequency = Integer.highestOneBit(Math.clamp(Math.round(cam.side() / 4300f), 4, MAX_FREQUENCY));
            double dx = cam.regional() ? cam.span() / cam.side() : 1 / (MapCamera.GLOBE_SCALE * cam.zoom());
            float footprint = (float)(dx * frequency / size);
            fine = 1 - smooth((footprint * 5.4f - .19f) / .34f);
            micro = 1 - smooth((footprint * 11.7f - .18f) / .31f);
            amplitude = Math.min(.22, scale / frequency * .07);
            twist = cam.side() * .00005741;
            // Never join the two edges of a partial packet across a seam.
            boolean full = s.span() == cam.side();
            tiled = cam.regional() && full && wrapX && wrapZ && cam.span() == cam.side();
            wholeGlobe = !cam.regional() && full && s.centerX() == 0 && s.centerZ() == 0;
            // Decoding and polar filtering depend on the immutable packet,
            // full-world padding and projection, never on the pose. Keep the
            // zoom-dependent footprint above local to this frame.
            if (previous instanceof Field old && old.packet == s && old.scale == scale
                    && old.wrapX == wrapX && old.wrapZ == wrapZ && old.wholeGlobe == wholeGlobe) {
                data = old.data;
                northLow = old.northLow;
                northHigh = old.northHigh;
                southLow = old.southLow;
                southHigh = old.southHigh;
                empty = old.empty;
                return;
            }
            data = new float[stride * stride * 4];
            for (int z = 0; z < n; z++) {
                int j = z + 2;
                // At high latitudes one latitude step spans many longitude
                // samples. Filter the two cloud channels once per packet row.
                float spacing = wholeGlobe ? (float) (2 * Math.sin(Math.PI * (z + .5) / n)) : 1;
                int radius = spacing < 1 ? (int) (1 / spacing) : 0;
                for (int i = 0; i < stride; i++) {
                    int x = full && wrapX ? Math.floorMod(i - 2, n) : Math.clamp(i - 2, 0, n - 1);
                    int at = (j * stride + i) * 4;
                    float rain = s.strength(x, z) / 255f;
                    // Join the cloud padding at the displayed meridian only
                    // for a complete globe. Radar still obeys the world border.
                    int lon = wholeGlobe && !wrapX ? Math.floorMod(i - 2, n) : x;
                    data[at] = s.lowCloud(lon, z) / 255f;
                    data[at + 1] = s.highCloud(lon, z) / 255f;
                    if (radius > 0) {
                        float weight = 1;
                        for (int k = -radius; k <= radius; k++) {
                            if (k == 0) continue;
                            float w = 1 - Math.abs(k) * spacing;
                            int other = lon + k;
                            if (other < 0) other += n;
                            else if (other >= n) other -= n;
                            data[at] += w * (s.lowCloud(other, z) / 255f);
                            data[at + 1] += w * (s.highCloud(other, z) / 255f);
                            weight += w;
                        }
                        data[at] /= weight;
                        data[at + 1] /= weight;
                    }
                    data[at + 2] = rain;
                    // Interpolate snow mass, never the phase number of a dry cell.
                    data[at + 3] = rain * switch (s.phase(x, z)) {
                        case AtmosphereMapPackets.SNOW -> 1f;
                        case AtmosphereMapPackets.MIXED -> .5f;
                        default -> 0f;
                    };
                    if (data[at] + data[at + 1] + rain > 0) empty = false;
                }
            }
            for (int j = 0; j < 2; j++) {
                int top = full && wrapZ ? n + j : 2, bottom = full && wrapZ ? 2 + j : n + 1;
                int width = stride * 4;
                System.arraycopy(data, top * width, data, j * width, width);
                System.arraycopy(data, bottom * width, data, (n + 2 + j) * width, width);
            }
            if (wholeGlobe) {
                for (int x = 0; x < n; x++) {
                    northLow += s.lowCloud(x, 0) / (255f * n);
                    northHigh += s.highCloud(x, 0) / (255f * n);
                    southLow += s.lowCloud(x, n - 1) / (255f * n);
                    southHigh += s.highCloud(x, n - 1) / (255f * n);
                }
            }
        }

        void draw(int[] pixels, int size, MapRaster.Camera cam) {
            // Same orthographic cube as MapRaster.unproject, with the ray basis
            // computed once. Avoid allocating vectors and arrays per globe pixel.
            Vec3 right = MapCamera.unrotate(new Vec3(1, 0, 0), cam.yaw(), cam.pitch());
            Vec3 down = MapCamera.unrotate(new Vec3(0, -1, 0), cam.yaw(), cam.pitch());
            Vec3 eye = MapCamera.unrotate(new Vec3(0, 0, 1), cam.yaw(), cam.pitch());
            double pixel = cam.regional() ? cam.span() / cam.side() / size : 1 / (size * MapCamera.GLOBE_SCALE * cam.zoom());
            double centerU = cam.centerX() / cam.side(), centerV = cam.centerZ() / cam.side();
            // Project the cube's bounds along the screen axes once. Skip
            // empty margins without allocating another mask or texture.
            int left = cam.regional() ? 0 : margin(right, pixel, size);
            int top = cam.regional() ? 0 : margin(down, pixel, size);
            // Reuse the last four height rows. The mean at (x-1,y-3..4)
            // softens the shadow below the existing northwest light.
            float[] previous = new float[size], older = new float[size];
            float[] third = new float[size], row = new float[size];
            // Seed only a complete tiled sheet from its opposite edge.
            // Never wrap a partial window or cast beyond the globe.
            for (int y = tiled ? -4 : top; y < size - top; y++) {
                int sourceY = y < 0 ? Math.floorMod(y, size) : y;
                double sy = (sourceY + .5 - size * .5) * pixel;
                float far = tiled ? (row[size - 1] + third[size - 1]) * .5f : 0;
                float nw = tiled ? previous[size - 1] : left == 0 ? Float.NaN : 0;
                for (int x = left; x < size - left; x++) {
                    double sx = (x + .5 - size * .5) * pixel;
                    float prior = previous[x];
                    float cast = far;
                    far = (row[x] + third[x]) * .5f;
                    row[x] = 0;
                    double u = centerU + sx, v = centerV + sy;
                    double tx = u, tz = v, depth = 0;
                    if (!cam.regional()) {
                        double a = sx * right.x() + sy * down.x();
                        double b = sx * right.y() + sy * down.y();
                        double c = sx * right.z() + sy * down.z();
                        double t = Math.min(hit(a, eye.x()), Math.min(hit(b, eye.y()), hit(c, eye.z())));
                        a += t * eye.x();
                        b += t * eye.y();
                        c += t * eye.z();
                        double dominant = Math.max(Math.abs(a), Math.max(Math.abs(b), Math.abs(c)));
                        if (dominant > 1.00000001) {
                            nw = prior;
                            continue;
                        }
                        // A weather packet uses geographic coordinates. Undo the display
                        // projection at the same cube hit as map picking.
                        var geographic = MapProjection.geographic(a, b, c);
                        double gx = geographic.x(), gy = geographic.y(), gz = geographic.z();
                        u = Math.atan2(gx, gz) / (2 * Math.PI);
                        v = -Math.atan2(gy, Math.sqrt(gx * gx + gz * gz)) / Math.PI;
                        // The closing meridian and south pole are exact hits on
                        // odd-sized rasters. Keep them inside the half-open grid.
                        if (u == .5 && !wrapX) u = .5 - Math.ulp(1.0);
                        if (v == .5 && !wrapZ) v = .5 - Math.ulp(1.0);
                        // Match inspect(), whose surface.direction returns the normalized
                        // display ray. Keep the same continuous noise across all six faces.
                        double k = .41 / Math.sqrt(a * a + c * c + b * b);
                        tx = a * k;
                        tz = -b * k;
                        depth = c * k * frequency;
                    }
                    row[x] = shade(pixels, y * size + x, u, v, tx, tz, depth, y == 0 && !tiled ? Float.NaN : nw, cast, null);
                    nw = prior;
                }
                float[] next = third;
                third = older;
                older = previous;
                previous = row;
                row = next;
            }
        }

        private static int margin(Vec3 axis, double pixel, int size) {
            double extent = Math.abs(axis.x()) + Math.abs(axis.y()) + Math.abs(axis.z());
            return Math.max(0, (int) (.5 * size - extent / pixel) - 1);
        }

        private static double hit(double p, double d) {
            return Math.abs(d) < 1e-12 ? Double.POSITIVE_INFINITY : (Math.copySign(1, d) - p) / d;
        }

        // Centred quadratic B-splines join adjacent cells with a continuous slope.
        // Nonnegative weights preserve the phase mixture without ringing beyond
        // the local footprint or inventing new precipitation peaks.
        private float row(int i, float l, float r) {
            return data[i] + l * (data[i - 4] - data[i]) + r * (data[i + 4] - data[i]);
        }

        private float read(int i, float x, float z) {
            float l = .5f * (1 - x) * (1 - x), r = .5f * x * x;
            float centre = row(i, l, r);
            return centre + .5f * ((1 - z) * (1 - z) * (row(i - stride * 4, l, r) - centre)
                    + z * z * (row(i + stride * 4, l, r) - centre));
        }

        // Reuse the painted field, including its pole filter, wrap padding and
        // precipitation-weighted snow. Stop before lighting and fine detail.
        @Override public Reading inspect(MapRaster.Camera cam, double x, double z) {
            double u = x / cam.side(), v = z / cam.side();
            double tx = u, tz = v, depth = 0;
            if (!cam.regional()) {
                Vec3 p = cam.surface().direction(x, z);
                tx = p.x() * .41;
                tz = -p.y() * .41;
                depth = p.z() * .41 * frequency;
                if (u == .5 && !wrapX) u = .5 - Math.ulp(1.0);
                if (v == .5 && !wrapZ) v = .5 - Math.ulp(1.0);
            }
            Reading cursor = new Reading();
            shade(null, 0, u, v, tx, tz, depth, 0, 0, cursor);
            return cursor.rate < 0 ? null : cursor;
        }

        private float shade(int[] pixels, int at, double u, double v, double tx, double tz, double w, float nw, float cast,
                            Reading cursor) {
            if ((!wrapX && (u < -.5 || u >= .5)) || (!wrapZ && (v < -.5 || v >= .5))) return 0;
            double dx = u - cx, dz = v - cz;
            if (wrapX) dx -= Math.floor(dx + .5);
            if (wrapZ) dz -= Math.floor(dz + .5);
            double gx = dx * scale + .5 * n, gz = dz * scale + .5 * n;
            // A full globe already covers every in-world pick. At its last playable
            // longitude or latitude, nextDown(.5) + .5 can round to 1. The two
            // padding cells cover that endpoint and the noise offset (< .25 cell).
            if (!wholeGlobe && (gx < 0 || gz < 0 || gx >= n || gz >= n)) return 0;
            // World-anchored, periodic turbulence. The packet and camera can
            // move independently without reseeding or stretching the texture.
            // Oblique projections alternate between octaves so no face
            // reduces all of them to stripes. Regional views retain w = 0.
            double x = tx * frequency + twist, z = tz * frequency - .67 * twist;
            float flow = noise(x + .41*w, z + .89*w, frequency);
            float curl = noise(z + 3.71 - .78*w, -x + 2.19 + .65*w, frequency);
            gx += 2 + flow * amplitude;
            gz += 2 + curl * amplitude;
            int a = (int) gx, b = (int) gz;
            int cell = (a + b * stride) * 4;
            float fx = (float) (gx - a), fz = (float) (gz - b);
            float low = read(cell, fx, fz);
            float high = read(cell + 1, fx, fz);
            // All longitudes converge within the last cell. Approach the
            // mean of this pole only, without smearing radar or snow phase.
            if (wholeGlobe) {
                double distance = (.5 - Math.abs(v)) * n;
                if (distance < 1) {
                    float mix = smooth((float) (1 - distance));
                    low += mix * ((v < 0 ? northLow : southLow) - low);
                    high += mix * ((v < 0 ? northHigh : southHigh) - high);
                }
            }
            float rate = read(cell + 2, fx, fz);
            if (cursor != null) {
                cursor.low = low;
                cursor.high = high;
                cursor.rate = unit(rate);
                cursor.snow = read(cell + 3, fx, fz);
                return 0;
            }
            // A globe reading that rounds below 5% is labelled clear. Never paint a
            // cloud there, including when a neighbouring bank casts a long shadow.
            if (wholeGlobe ? Math.max(low, high) < .045f && rate <= .012f
                    : low + high < .04f && rate < .012f) return 0;

            // The visible body comes from the simulated sheet. Its shoulder
            // carries high ice across the gaps between individual rain cores.
            // Fine turbulence changes relief, never cuts holes through the deck.
            // Bending all octaves by the same large offset stretched fine
            // detail into parallel lines. Only bend the broad shapes here.
            double bx = x + .12 * curl, bz = z - .11 * flow;
            float billow = noise(3*bx + bz - .84*w, 3*bz - bx + 2.05*w, frequency);
            // On a globe any single plane flattens to stripes when viewed
            // edge-on. Spend the two detail/ice samples on adjacent slices
            // of a continuous field and share the coarse billow with ice.
            float detail = fine > 0 ? fine * (wholeGlobe
                    ? 1.4f * volume(8*x + 3*z, 8*z - 3*x, 8*w)
                    : noise(6*bx - 2*bz + 5*w, 6*bz + 2*bx - 4*w, frequency)) : 0;
            float grain = micro > 0 ? micro * noise(10*x + 4*z - 7*w, 10*z - 4*x + 9*w, frequency) : 0;
            float ice = wholeGlobe ? billow
                    : fine > 0 ? fine * noise(3*x + 5*z - 6*w, 5*z - 3*x - 4*w, frequency) : 0;
            float texture = .08f * flow + .14f * billow + .12f * detail + .11f * grain;
            float height, radarWeight = 1;
            int cloud;
            if (wholeGlobe) {
                // Broad scallops on the lower bank and lighter streaks above. The
                // existing relief taps shape each deck only within its own cover.
                float crest = smooth(.5f + .70f * billow + .30f * detail + .36f * grain);
                float body = smooth((low - .03f) * 2.05f);
                float rim = smooth((low + .04f + 1.35f * texture) * 2.8f);
                float depth = smooth((low - .045f) * 9) * (.40f * body + .60f * rim) * (.75f + .25f * crest);
                float wisps = smooth((high + .13f * ice + .12f * detail + .12f * grain) * 2.70f);
                float veil = smooth((high - .045f) * 8) * (.35f * smooth((high + .04f) * 1.80f) + .65f * wisps)
                        * (.84f + .16f * crest);
                height = depth * (.82f + .21f * billow + .20f * detail + .13f * grain) + .55f * veil;
                float slope = Float.isNaN(nw) ? 0 : height - nw;
                float light = .66f + .16f * depth + .18f * detail + .14f * grain + 2.4f * slope + .09f * billow;
                // A foreshortened neighbour can darken the lee, never enlarge it.
                if (cast > height) light -= Math.min(.34f, (cast - height) * 1.25f);
                float dry = 1 - smooth(rate / .012f);
                // A bounded globe puts unrelated weather side by side at the closing
                // meridian. Feather unmatched radar ink over the final 1/192 turn
                // (less than one packet cell). Never add rain or alter cursor data.
                if (!wrapX && rate > 0 && .5 - Math.abs(u) < 1.0 / 192) {
                    int opposite = (b * stride + (u < 0 ? n + 2 : 2)) * 4;
                    float other = read(opposite + 2, 0, fz);
                    float frozen = read(opposite + 3, 0, fz);
                    float local = read(cell + 3, fx, fz);
                    float shared = Math.min(local, frozen) + Math.min(rate - local, other - frozen);
                    float edge = 1 - smooth((float) ((.5 - Math.abs(u)) * 192));
                    // When there is no visible bank the rain or snow is the entire
                    // observation. Keep it on its own side, even at the last pixel.
                    edge *= smooth((depth + veil) * 4);
                    radarWeight -= edge * (1 - unit(shared / rate));
                    // Otherwise a dense cloud still steps down abruptly under the fading radar.
                    dry += edge * Math.max(0, 1 - smooth(other / .012f) - dry);
                }
                float dense = smooth((low - .50f) * 2.70f) * dry;
                float alpha = (.625f + .245f * dense) * depth + .47f * veil * (1 - depth);
                int a8 = channel(255 * alpha);
                // Fine steps make translucent fringes read as pixels at the
                // default zoom. Preserve smooth coverage across the bright tops.
                if (a8 < 96) a8 = (a8 + 4) & ~7;
                cloud = a8 == 0 ? 0 : a8 << 24 | cloudInk(light);
            } else {
                float column = unit(low + .24f * high);
                float body = smooth((column - .06f) * 1.75f);
                float rim = smooth((column + texture - .10f) * 2.05f);
                float depth = (.39f * body + .61f * rim) * smooth(low * 6);
                float veil = (.46f * smooth((high - .06f) * 2.25f)
                        + .54f * smooth((high + .08f * ice + .08f * detail + .11f * grain - .10f) * 2.45f)) * smooth(high * 6);
                height = depth * (.83f + .15f * billow + .16f * detail + .11f * grain) + .62f * veil;
                if (at < 0) return height; // wrap prefill
                if (Float.isNaN(nw)) nw = height;
                float slope = height - nw;
                float light = unit(.70f + .14f * depth + 2.05f * slope + .15f * grain + .095f * detail);
                float alpha = .82f * depth + .32f * veil * (1 - depth);
                if (cast > height && rate < .012f && alpha >= .002f) {
                    float shadow = Math.min(.26f, .90f * (cast - height))
                            * Math.min(1, alpha * 12) * (1 - rate / .012f);
                    float combined = alpha + (1 - alpha) * shadow;
                    light *= alpha / combined;
                    alpha = combined;
                }
                cloud = over(0, lerp(0x1a3255, 0xfffffb, light), alpha);
            }
            int out = cloud;
            if (rate > .012f) {
                float snow = unit(read(cell + 3, fx, fz) / rate);
                float r = unit(rate * (1 + .12f * detail + .07f * grain));
                // The wire already carries square-root precipitation strength.
                int radar = r < .27f ? lerp(0x58ffe3, 0x02cfee, r / .27f)
                        : r < .52f ? lerp(0x02cfee, 0x1863f3, (r - .27f) * 4)
                        : lerp(0x1863f3, 0x372088, unit((r - .52f) * 3.4f));
                float coverage = smooth((r - .012f) * 4.4f);
                float wet = coverage * (.39f + .52f * smooth(r * 1.68f));
                if (snow > 0) {
                    // Ice follows the same folds as the cloud above it.
                    float fleck = smooth((.46f * ice + .28f * detail + .42f * billow + .10f) * 1.9f);
                    radar = lerp(radar, lerp(0x78bef3, 0xf4ffff, unit(.19f + .36f * r + fleck)), snow);
                    wet = unit(wet + coverage * snow * .28f * fleck);
                }
                out = over(out, radar, wet * radarWeight);
            }
            // Limit the whole weather sheet once, before compositing over terrain.
            // Straight RGB stays unchanged so radar colours survive the opacity limit.
            int opacity = out >>> 24;
            if (opacity > 0) {
                if (opacity > 80) {
                    // Quadratic shoulder: unit slope at 80, flat at 240. The
                    // globe's dry crests can exceed the radar ceiling on their
                    // own, but no radar pixel can push them higher.
                    int excess = Math.min(opacity - 80, 160);
                    opacity = 80 + excess - (excess * excess + 160) / 320;
                    if (wholeGlobe) opacity = Math.max(opacity, cloud >>> 24);
                }
                int rgb = out & 0xffffff;
                pixels[at] = pixels[at] == 0 ? opacity << 24 | rgb : over(pixels[at], rgb, opacity / 255f);
            }
            return height;
        }
    }

    // Glacial blue to ivory. Even the darkest ink keeps the blue-red
    // separation below that of the saturated rain returns.
    private static int cloudInk(float light) {
        return light < .32f ? 0x789bbb : light < .52f ? 0x9fbdd6 : light < .68f ? 0xbfd4e8
                : light < .80f ? 0xd9e7f3 : light < .92f ? 0xeff6fc : 0xfffef1;
    }

    private static float unit(float x) { return x <= 0 ? 0 : x >= 1 ? 1 : x; }
    // The lighting ramps spend much of a dense sheet pinned at their ends.
    // Both endpoints are fixed points of fade, so skip the polynomial there.
    private static float smooth(float x) { return x <= 0 ? 0 : x >= 1 ? 1 : fade(x); }
    private static float fade(float x) { return x * x * (3 - 2 * x); }

    private static float hash(int x, int z) {
        int h = x * 0x6b43a9b5 ^ z * 0x4ef34c21 ^ 0x73bc45a9;
        h = (h ^ (h >>> 16)) * 0x7feb352d;
        h = (h ^ (h >>> 15)) * 0x846ca68b;
        return (h >>> 8) * 0x1.0p-23f - 1;
    }

    // Immutable 4 KiB lattice shared by all workers. Power-of-two periods
    // avoid modulo and repeated hash calculations inside the pixel loop.
    private static final int MAX_FREQUENCY = 32;
    private static final float[] NOISE = lattice();
    private static float[] lattice() {
        float[] result = new float[MAX_FREQUENCY * MAX_FREQUENCY];
        for (int i = 0; i < result.length; i++) result[i] = hash(i % MAX_FREQUENCY, i / MAX_FREQUENCY);
        return result;
    }

    private static float noise(double x, double z, int period) {
        int ix = (int) Math.floor(x), iz = (int) Math.floor(z), mask = period - 1;
        // Subtracting floor already bounds both fractions in [0,1], including
        // negative coordinates and a possible round up to 1 when cast to float.
        float tx = fade((float) (x - ix)), tz = fade((float) (z - iz));
        return plane(ix, iz, tx, tz, mask);
    }

    private static float plane(int ix, int iz, float tx, float tz, int mask) {
        int left = ix & mask, right = (ix + 1) & mask;
        int top = (iz & mask) * MAX_FREQUENCY, bottom = ((iz + 1) & mask) * MAX_FREQUENCY;
        float a = NOISE[top + left], b = NOISE[bottom + left];
        a += tx * (NOISE[top + right] - a);
        b += tx * (NOISE[bottom + right] - b);
        return a + tz * (b - a);
    }

    // Reuse the 4 KiB lattice. Slice k+1 here is slice k at the start
    // of the next interval, so rotating past an integer depth is smooth.
    private static float volume(double x, double y, double z) {
        int i = (int) Math.floor(x), j = (int) Math.floor(y), k = (int) Math.floor(z);
        float tx = fade((float) (x - i)), ty = fade((float) (y - j)), tz = fade((float) (z - k));
        i += k * 7;
        j += k * 13;
        float a = plane(i, j, tx, ty, MAX_FREQUENCY - 1);
        return a + tz * (plane(i + 7, j + 13, tx, ty, MAX_FREQUENCY - 1) - a);
    }

    // RGB and alpha are nonnegative byte-range floats. Add in double to
    // preserve Math.round's half-up boundary even just below 0.5f.
    static int channel(float value) { return (int) (value + .5d); }

    private static int lerp(int a, int b, float t) {
        int r = channel((a >> 16) * (1 - t) + (b >> 16) * t);
        int g = channel((a >> 8 & 255) * (1 - t) + (b >> 8 & 255) * t);
        int blue = channel((a & 255) * (1 - t) + (b & 255) * t);
        return r << 16 | g << 8 | blue;
    }

    private static int over(int below, int rgb, float opacity) {
        int a = channel(255 * opacity);
        if (a <= 0) return below;
        int base = below >>> 24;
        if (base == 0 || a == 255) return a << 24 | rgb;
        int sum = 255 * a + base * (255 - a);
        return ((sum + 127) / 255) << 24 | lerp(below & 0xffffff, rgb, 255f * a / sum);
    }
}
