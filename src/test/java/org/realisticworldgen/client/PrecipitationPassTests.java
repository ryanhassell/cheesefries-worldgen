package org.realisticworldgen.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.atmosphere.AtmosphereNow;
import org.realisticworldgen.planet.atmosphere.WeatherSample;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.List;
import java.util.function.IntUnaryOperator;

import static net.minecraft.world.level.biome.Biome.Precipitation.*;
import static org.junit.jupiter.api.Assertions.*;

class PrecipitationPassTests {
    private final Site site = new Site();
    private final PrecipitationPass columns = new PrecipitationPass(site);
    private final PrecipitationPass splashes = new PrecipitationPass(site);

    // Only the game reads are stand-ins. Count all weather access through the real pass and facade.
    private static final class Site implements PrecipitationPass.Reads, AtmosphereFacade.ViewSource {
        int vanillaLevels, vanillaColumns, loadedChecks, biomeReads, formsReads, samples, readyChecks;
        boolean missingWest;
        int impacts;
        boolean wet = true;
        public boolean impact(ClientLevel level, BlockPos pos) { impacts++; return wet; }
        float global = 1;
        float partial;
        Biome.Precipitation climate = RAIN;
        AtmosphereNow sample = at(1, 0);
        AtmospherePrecipitation.Forms forms = new AtmospherePrecipitation.Forms(0, 0, 1, 120, 64, 120);

        public boolean ready() { readyChecks++; return sample.ready(); }
        public AtmosphereNow player() { samples++; return sample; }
        public double healthFade() { return fail("health is already applied in the live view"); }
        public WeatherSample sampleAt(double x, double y, double z, double partial, WeatherSample out) {
            return fail("phase must not be resampled for each column");
        }
        public AtmospherePrecipitation.Forms forms(ClientLevel level) { formsReads++; return forms; }
        public float rain(ClientLevel level, float partial) {
            vanillaLevels++;
            this.partial = partial;
            return global;
        }
        public boolean loaded(ClientLevel level, BlockPos pos) {
            loadedChecks++;
            return !missingWest || (pos.getX() >> 4) >= 0;
        }
        public Biome.Precipitation biome(ClientLevel level, BlockPos pos) {
            vanillaColumns++;
            if (!loaded(level, pos)) return NONE;
            biomeReads++;
            return climate;
        }
    }

    private static AtmosphereNow at(float rain, float snow) {
        var p = new AtmosphereNow.Player(rain, snow, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        return new AtmosphereNow(true, 1, 1, 50, 50, 0, 1, 1, false, null, null, 0, 0, p, p, List.of(), List.of());
    }

    private void mode(boolean planet) {
        AtmosphereFacade.forceForTest(planet);
        AtmosphereFacade.viewForTest(site);
        AtmosphereView.publishForTest(site.sample);
    }

    @AfterEach void restore() {
        ClientAtmosphereGuard.reset();
        AtmosphereView.publishForTest(AtmosphereNow.EMPTY);
        AtmosphereFacade.viewForTest(null);
        AtmosphereFacade.forceForTest(null);
    }

    // 26.3 extractRenderState checks the clipped height before asking for phase at camera Y.
    private int extract(int radius, int y, IntUnaryOperator roof) {
        if (LocalWeatherView.suppressesVanillaPrecipitation(null) || columns.columns(null, .25f) <= 0) return 0;
        var pos = new BlockPos.MutableBlockPos();
        int visible = 0;
        for (int z = -radius; z <= radius; z++) for (int x = -radius; x <= radius; x++) {
            int h = roof.applyAsInt(x);
            int bottom = Math.max(y - radius, h);
            if (AtmospherePrecipitation.columnTopOf(y + radius, h, bottom, columns.ceiling()) == bottom) continue;
            if (columns.at(null, pos.set(x, y, z)) != NONE) visible++;
        }
        return visible;
    }

    // Flat roof at a fixed height makes the 26.3 splash attempt count independent of random offsets.
    private int tick(int y, int roof, boolean decreased, boolean minimal) {
        float intensity = splashes.splashes(null, 1);
        int tries = (int) (.225F * 441 * intensity * intensity) / (decreased ? 2 : 1);
        int hits = 0;
        var pos = new BlockPos(0, roof, 0);
        for (int i = 0; i < tries; i++) {
            if (roof <= -64 || Math.abs(roof - y) > 10 || splashes.at(null, pos) != RAIN) continue;
            hits++;
            if (minimal) break;
        }
        return hits;
    }

    @Test void fullPlanetRainSkipsAllFallbackCallsEvenInDryBiomes() {
        mode(true);
        site.climate = NONE;
        assertEquals(441, extract(10, 70, x -> 64));
        assertEquals(99, tick(70, 64, false, false));
        assertEquals(540, site.loadedChecks);
        assertEquals(2, site.formsReads);
        assertEquals(2, site.samples);
        assertEquals(0, site.vanillaLevels + site.vanillaColumns + site.biomeReads);
    }

    @Test void wetCameraDoesNotMakeDryRoofSplashAndRendererDoesNotProbeImpacts() {
        mode(true);
        site.wet = false;
        assertEquals(441, extract(10, 70, x -> 64));
        assertEquals(0, site.impacts);
        assertEquals(0, tick(70, 64, false, false));
        assertEquals(99, site.impacts);
        site.missingWest = true;
        assertEquals(NONE, splashes.at(null, new BlockPos(-1, 64, 0)));
        assertEquals(99, site.impacts);
        site.wet = true;
        assertEquals(RAIN, splashes.at(null, new BlockPos(0, 64, 0)));
        assertEquals(100, site.impacts);
        mode(false);
        assertEquals(99, tick(70, 64, false, false));
        assertEquals(100, site.impacts);
    }

    @Test void vanillaPassesThroughPartialTicksPhaseAndUnloadedChecksExactlyOnce() {
        mode(false);
        site.climate = SNOW;
        assertEquals(441, extract(10, 180, x -> 64));
        assertEquals(.25f, site.partial);
        assertEquals(SNOW, columns.at(null, BlockPos.ZERO));
        assertEquals(0, tick(70, 64, false, false));
        assertEquals(1f, site.partial);
        assertEquals(2, site.vanillaLevels);
        assertEquals(541, site.vanillaColumns);
        assertEquals(541, site.biomeReads);
        assertEquals(541, site.loadedChecks);
        assertEquals(0, site.formsReads + site.samples + site.readyChecks);
        site.missingWest = true;
        assertEquals(28, extract(3, 70, x -> 64));
        assertEquals(590, site.vanillaColumns);
        assertEquals(569, site.biomeReads);
    }

    @Test void rainCanFallOnARoofOrThroughAnOpeningButNotBehindAClipOrInMissingChunks() {
        mode(true);
        site.missingWest = true;
        assertEquals(231, extract(10, 70, x -> 73));
        assertEquals(441, site.loadedChecks);
        assertEquals(1, splashes.splashes(null, 1));
        assertEquals(NONE, splashes.at(null, new BlockPos(-1, 73, 0)));
        assertEquals(21, extract(10, 70, x -> x == 0 ? 64 : 80));
        assertEquals(463, site.loadedChecks);
        assertEquals(0, extract(10, 130, x -> 64));
        assertEquals(0, tick(130, 64, false, false));
        assertEquals(463, site.loadedChecks);
        assertEquals(28, extract(3, 121, x -> 64)); // 28 loaded columns can still end below the eye
        assertEquals(49, tick(70, 73, true, false));
        assertEquals(1, tick(70, 73, false, true));
        assertFalse(LocalRain.candidateVisible(false, 64, 100));
        assertFalse(LocalRain.candidateVisible(true, 73, 72));
        assertTrue(LocalRain.candidateVisible(true, 73, 73));
        assertEquals(0, site.vanillaLevels + site.vanillaColumns + site.biomeReads);
    }

    @Test void liquidStreaksKeepRainMotionAndLightingAcrossTheSnowLine() {
        site.missingWest = true;
        var west = new BlockPos(-1, 268, 0);
        var east = new BlockPos(0, 268, 0);
        for (float snow : new float[]{.59f, .6f, .61f, .75f, .59f}) {
            site.sample = at(.6f, snow);
            mode(true);
            var dominant = snow > .6f ? SNOW : RAIN;
            assertEquals(dominant, AtmosphereFacade.precipitation(site.sample));
            assertEquals(AtmosphereFacade.rain(site.sample), columns.columns(null, .25f));
            assertEquals(RAIN, columns.at(null, east));
            assertEquals(NONE, columns.at(null, west));
            assertEquals(0, site.impacts);
            assertTrue(splashes.splashes(null, 1) > 0);
            assertEquals(dominant, splashes.at(null, east));
            assertEquals(dominant == RAIN ? 1 : 0, site.impacts);
            site.impacts = 0;
        }
        site.sample = at(0, 1);
        mode(true);
        assertEquals(0, columns.columns(null, 0));
        assertEquals(NONE, columns.at(null, east));
        assertEquals(0, site.vanillaLevels + site.vanillaColumns);
    }

    @Test void refreshesEachPassAcrossLocalWorldAndVanillaTransitions() {
        mode(true);
        assertEquals(1, columns.columns(null, .25f));
        assertEquals(120, columns.ceiling());
        site.sample = at(.2f, .4f);
        assertEquals(RAIN, columns.at(null, BlockPos.ZERO));
        assertTrue(splashes.splashes(null, 1) > 0);
        assertEquals(SNOW, splashes.at(null, BlockPos.ZERO));
        assertEquals(RAIN, columns.at(null, BlockPos.ZERO));
        mode(false);
        site.global = .3f;
        site.climate = NONE;
        assertEquals(.3f, columns.columns(null, .25f));
        assertTrue(Double.isNaN(columns.ceiling()));
        assertEquals(NONE, columns.at(null, BlockPos.ZERO));
        assertEquals(1, site.vanillaColumns);
        assertEquals(1, site.vanillaLevels);
    }

    @Test void unreadyFadedAndTrippedPlanetsNeverBorrowGlobalRain() {
        for (var sample : List.of(AtmosphereNow.EMPTY, AtmosphereHealthFade.apply(at(1, 0), 0), at(0, 1))) {
            site.sample = sample;
            mode(true);
            assertEquals(0, extract(10, 70, x -> 64));
            assertEquals(0, tick(70, 64, false, false));
        }
        int reads = site.readyChecks + site.formsReads + site.samples;
        site.sample = at(1, 0);
        mode(true);
        ClientAtmosphereGuard.trip("disabled weather test", new IllegalStateException("test only"));
        assertEquals(0, extract(10, 70, x -> 64));
        assertEquals(0, tick(70, 64, false, false));
        assertEquals(reads, site.readyChecks + site.formsReads + site.samples);
        assertEquals(0, site.loadedChecks + site.vanillaLevels + site.vanillaColumns);
        mode(false);
        assertEquals(441, extract(10, 70, x -> 64));
        assertEquals(99, tick(70, 64, false, false));
        assertEquals(540, site.vanillaColumns);
    }

    @Test void drizzleAndVirgaKeepSeparateColumnAndSplashScales() {
        mode(true);
        site.forms = new AtmospherePrecipitation.Forms(1, 0, 1, 120, 64, 120);
        assertEquals(441, extract(10, 70, x -> 64));
        assertEquals(8, tick(70, 64, false, false));
        site.forms = new AtmospherePrecipitation.Forms(0, 1, 0, 120, 64, 120);
        assertEquals(0, extract(10, 70, x -> 64));
        assertEquals(0, tick(70, 64, false, false));
        assertEquals(449, site.loadedChecks);
    }

    @Test void frozenPrecipitationChecksTheSameStreamingCacheAsRain() throws IOException {
        // The guard must run before both the particle and impact heightmap reads.
        for (var emitter : List.of(LocalSnow.class, LocalHail.class)) {
            try (var in = emitter.getResourceAsStream(emitter.getSimpleName() + ".class")) {
                assertNotNull(in);
                int guarded = 0;
                for (var method : ClassFile.of().parse(in.readAllBytes()).methods()) {
                    if (method.code().isEmpty()) continue;
                    boolean checked = false;
                    for (var op : method.code().get()) {
                        if (!(op instanceof InvokeInstruction call)) continue;
                        String owner = call.owner().asInternalName();
                        if (owner.equals("net/minecraft/client/multiplayer/ClientLevel"))
                            assertFalse(call.name().equalsString("hasChunk"), "ClientLevel also accepts missing chunks");
                        if (owner.equals("org/realisticworldgen/client/PrecipitationPass")
                                && call.name().equalsString("loadedColumn")) checked = true;
                        if (owner.equals("org/realisticworldgen/fabric/Heights") && call.name().equalsString("free")) {
                            assertTrue(checked, emitter.getSimpleName() + "." + method.methodName());
                            guarded++;
                        }
                    }
                }
                assertEquals(emitter == LocalHail.class ? 3 : 1, guarded);
            }
        }
    }
}
