package org.realisticworldgen.client;

import org.realisticworldgen.atlas.MapCamera;
import org.realisticworldgen.atlas.MapRaster;
import org.realisticworldgen.fabric.AtmosphereMapPackets;
import org.realisticworldgen.planet.Vec3;

/** CPU-only satellite and radar overlay. Inputs are snapshots. No client or world lookups. */
public final class PlanetWeatherRaster {
    private PlanetWeatherRaster() {}

    /** Source-over into straight ARGB. Transparent destinations retain full source RGB. */
    public static void paint(int[] argb, int size, MapRaster.Camera cam, AtmosphereMapPackets.State sample) {
        if (sample == null || cam == null || cam.surface() == null || size <= 0 || argb == null || size > argb.length / size
                || cam.side() <= 0 || !cam.surface().latitudeLongitude()) return;
        if (cam.regional() ? !(cam.span() > 0) : !(cam.zoom() > 0)) return;
        var field = new Field(cam, sample);
        if (!field.empty) field.draw(argb, size, cam);
    }

    private static final class Field {
        final int n, stride, frequency;
        final double cx, cz, scale;
        final boolean wrapX, wrapZ;
        final float[] data;
        boolean empty = true;

        Field(MapRaster.Camera cam, AtmosphereMapPackets.State s) {
            n = s.grid();
            stride = n + 2;
            wrapX = cam.surface().wrapsX();
            wrapZ = cam.surface().wrapsZ();
            cx = s.centerX() / (double) cam.side();
            cz = s.centerZ() / (double) cam.side();
            scale = n * (double) cam.side() / s.span();
            frequency = Integer.highestOneBit(Math.clamp(Math.round(cam.side() / 1800f), 8, 128));
            // Pad with the adjacent cell only for a complete wrapped axis.
            // Never join the two edges of a partial packet across a seam.
            boolean full = s.span() == cam.side();
            data = new float[stride * stride * 4];
            for (int j = 0; j < stride; j++) {
                int z = full && wrapZ ? Math.floorMod(j - 1, n) : Math.clamp(j - 1, 0, n - 1);
                for (int i = 0; i < stride; i++) {
                    int x = full && wrapX ? Math.floorMod(i - 1, n) : Math.clamp(i - 1, 0, n - 1);
                    int at = (j * stride + i) * 4;
                    float rain = s.strength(x, z) / 255f;
                    data[at] = s.lowCloud(x, z) / 255f;
                    data[at + 1] = s.highCloud(x, z) / 255f;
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
        }

        void draw(int[] pixels, int size, MapRaster.Camera cam) {
            // Same orthographic cube as MapRaster.unproject, with the ray basis
            // computed once. Avoid allocating vectors and arrays per globe pixel.
            Vec3 right = MapCamera.unrotate(new Vec3(1, 0, 0), cam.yaw(), cam.pitch());
            Vec3 down = MapCamera.unrotate(new Vec3(0, -1, 0), cam.yaw(), cam.pitch());
            Vec3 eye = MapCamera.unrotate(new Vec3(0, 0, 1), cam.yaw(), cam.pitch());
            double pixel = cam.regional() ? cam.span() / cam.side() / size : 1 / (size * MapCamera.GLOBE_SCALE * cam.zoom());
            double centerU = cam.centerX() / cam.side(), centerV = cam.centerZ() / cam.side();
            float[] heights = new float[size];
            for (int y = 0; y < size; y++) {
                double sy = (y + .5 - size * .5) * pixel;
                float nw = Float.NaN;
                for (int x = 0; x < size; x++) {
                    double sx = (x + .5 - size * .5) * pixel;
                    float prior = heights[x];
                    heights[x] = 0;
                    double u = centerU + sx, v = centerV + sy;
                    if (!cam.regional()) {
                        double a = sx * right.x() + sy * down.x();
                        double b = sx * right.y() + sy * down.y();
                        double c = sx * right.z() + sy * down.z();
                        double t = Math.min(hit(a, eye.x()), Math.min(hit(b, eye.y()), hit(c, eye.z())));
                        a += t * eye.x();
                        b += t * eye.y();
                        c += t * eye.z();
                        if (Math.max(Math.abs(a), Math.max(Math.abs(b), Math.abs(c))) > 1.00000001) {
                            nw = prior;
                            continue;
                        }
                        u = Math.atan2(a, c) / (2 * Math.PI);
                        v = -Math.atan2(b, Math.sqrt(a * a + c * c)) / Math.PI;
                    }
                    heights[x] = shade(pixels, y * size + x, u, v, y == 0 ? Float.NaN : nw);
                    nw = prior;
                }
            }
        }

        private static double hit(double p, double d) {
            return Math.abs(d) < 1e-12 ? Double.POSITIVE_INFINITY : (Math.copySign(1, d) - p) / d;
        }

        private float read(int i, float x, float z) {
            float top = data[i] + x * (data[i + 4] - data[i]);
            i += stride * 4;
            float bottom = data[i] + x * (data[i + 4] - data[i]);
            return top + z * (bottom - top);
        }

        float shade(int[] pixels, int at, double u, double v, float nw) {
            if ((!wrapX && (u < -.5 || u >= .5)) || (!wrapZ && (v < -.5 || v >= .5))) return 0;
            double dx = u - cx, dz = v - cz;
            if (wrapX) dx -= Math.floor(dx + .5);
            if (wrapZ) dz -= Math.floor(dz + .5);
            double gx = dx * scale + .5 * n, gz = dz * scale + .5 * n;
            if (gx < 0 || gz < 0 || gx >= n || gz >= n) return 0;
            // World-anchored, periodic turbulence. The packet and camera can
            // move independently without reseeding or stretching the texture.
            double x = u * frequency, z = v * frequency;
            float flow = noise(x, z, frequency);
            float curl = noise(z + 3.71, -x + 2.19, frequency);
            double amplitude = Math.min(.28, scale / frequency * .12);
            gx += .5 + flow * amplitude;
            gz += .5 + curl * amplitude;
            int a = (int) gx, b = (int) gz;
            int cell = (a + b * stride) * 4;
            float fx = (float) (gx - a), fz = (float) (gz - b);
            float low = read(cell, fx, fz);
            float high = read(cell + 1, fx, fz);
            float rate = read(cell + 2, fx, fz);
            if (low + high < .04f && rate < .012f) return 0;

            x += .38 * flow;
            z += .38 * curl;
            float billow = noise(2*x + z, 2*z - x, frequency);
            float detail = noise(5*x - 2*z, 5*z + 2*x, frequency);
            float grain = noise(11*x + 4*z, 11*z - 4*x, frequency);
            float streak = noise(x + z, 5*z - 4*x, frequency);
            float texture = .20f * flow + .22f * billow + .14f * detail + .08f * grain;
            float depth = smooth((low + .27f * high + texture - .19f) * 1.48f) * smooth(low * 5);
            float veil = smooth((high + .28f * streak + .11f * grain - .16f) * 1.65f) * smooth(high * 6);
            float height = depth * (.82f + .14f * detail + .1f * grain) + .27f * veil;
            // Difference along the light direction gives a bright NW rim and
            // shadow on the SE flank of the same cloud, including on the globe.
            if (Float.isNaN(nw)) nw = height;
            float light = unit(.58f + .29f * depth + 2.5f * (height - nw) + .14f * grain);
            int color = lerp(0x344f71, 0xfcffff, light);
            float alpha = .78f * depth + .32f * veil * (1 - depth);
            int out = over(0, color, alpha);
            if (rate > .012f) {
                float snow = unit(read(cell + 3, fx, fz) / rate);
                float r = unit(rate * (1 + .12f * detail + .07f * grain));
                // The wire already carries square-root precipitation strength.
                int radar = r < .27f ? lerp(0x58ffe3, 0x02cfee, r / .27f)
                        : r < .52f ? lerp(0x02cfee, 0x1863f3, (r - .27f) * 4)
                        : lerp(0x1863f3, 0x372088, unit((r - .52f) * 3.4f));
                float coverage = smooth((r - .012f) * 8);
                float wet = coverage * (.52f + .40f * smooth(r * 1.75f));
                if (snow > 0) {
                    float fleck = stipple(u, v, frequency * 4);
                    radar = lerp(radar, lerp(0x78bef3, 0xf4ffff, unit(.19f + .36f * r + fleck)), snow);
                    wet = unit(wet + coverage * snow * .28f * fleck);
                }
                out = over(out, radar, wet);
            }
            // Limit the whole weather sheet once, before compositing over terrain.
            // Straight RGB stays unchanged so radar colours survive the opacity limit.
            int opacity = out >>> 24;
            if (opacity > 0) {
                if (opacity > 80) {
                    // Quadratic shoulder: unit slope at 80, flat at 240. Leave
                    // at least 95/255 of the ground even under snow on thick cloud.
                    int excess = Math.min(opacity - 80, 160);
                    opacity = 80 + excess - (excess * excess + 160) / 320;
                }
                int rgb = out & 0xffffff;
                pixels[at] = pixels[at] == 0 ? opacity << 24 | rgb : over(pixels[at], rgb, opacity / 255f);
            }
            return height;
        }
    }

    private static float unit(float x) { return Math.clamp(x, 0, 1); }
    private static float smooth(float x) { x = unit(x); return x * x * (3 - 2 * x); }

    private static float hash(int x, int z) {
        int h = x * 0x6b43a9b5 ^ z * 0x4ef34c21 ^ 0x73bc45a9;
        h = (h ^ (h >>> 16)) * 0x7feb352d;
        h = (h ^ (h >>> 15)) * 0x846ca68b;
        return (h >>> 8) * 0x1.0p-23f - 1;
    }

    // Immutable 64 KiB lattice shared by all workers. Power-of-two periods
    // avoid modulo and repeated hash calculations inside the pixel loop.
    private static final float[] NOISE = lattice();
    private static float[] lattice() {
        float[] result = new float[128 * 128];
        for (int i = 0; i < result.length; i++) result[i] = hash(i & 127, i >> 7);
        return result;
    }

    private static float noise(double x, double z, int period) {
        int ix = (int) Math.floor(x), iz = (int) Math.floor(z), mask = period - 1;
        float tx = smooth((float) (x - ix)), tz = smooth((float) (z - iz));
        int left = ix & mask, right = (ix + 1) & mask;
        int top = (iz & mask) << 7, bottom = ((iz + 1) & mask) << 7;
        float a = NOISE[top + left], b = NOISE[bottom + left];
        a += tx * (NOISE[top + right] - a);
        b += tx * (NOISE[bottom + right] - b);
        return a + tz * (b - a);
    }

    private static float stipple(double u, double v, int period) {
        double x = (u + .5) * period, z = (v + .5) * period;
        int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
        int a = ix & (period - 1), b = iz & (period - 1);
        double dx = x - ix - .5 + .26 * hash(a, b), dz = z - iz - .5 + .26 * hash(b + 3, a + 1);
        return smooth((float) (1 - 26 * (dx * dx + dz * dz)));
    }

    private static int lerp(int a, int b, float t) {
        int r = Math.round((a >> 16) * (1 - t) + (b >> 16) * t);
        int g = Math.round((a >> 8 & 255) * (1 - t) + (b >> 8 & 255) * t);
        int blue = Math.round((a & 255) * (1 - t) + (b & 255) * t);
        return r << 16 | g << 8 | blue;
    }

    private static int over(int below, int rgb, float opacity) {
        int a = Math.round(255 * opacity);
        if (a <= 0) return below;
        int base = below >>> 24;
        if (base == 0 || a == 255) return a << 24 | rgb;
        int sum = 255 * a + base * (255 - a);
        return ((sum + 127) / 255) << 24 | lerp(below & 0xffffff, rgb, 255f * a / sum);
    }
}
