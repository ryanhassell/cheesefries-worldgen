package org.realisticworldgen.client;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.util.RandomSource;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;

import static net.minecraft.core.Direction.*;
import static org.junit.jupiter.api.Assertions.*;

class RiverLeafTests {
    @Test void minimalWindEffectsNeverSurveyOrBidAcrossChunkBoundaries() {
        var state=new Air.State();
        state.particles=ParticleStatus.MINIMAL;
        state.localWeather=state.skyOpen=true;
        state.wind=state.windX=1.2;
        state.random=RandomSource.create(243);
        var leaves=new AutumnLeaves();
        var river=new RiverLeafDrift();
        // No player or level. Neither effect may inspect terrain at a zero visual cap.
        assertEquals(0,RiverLeafParticle.softCap(state.particles));
        for(int x=-17;x<=17;x++) {
            state.x=x+.5;
            assertEquals(0,leaves.want(state));
            assertEquals(0,river.want(state));
        }
        assertEquals(RandomSource.create(243).nextLong(),state.random.nextLong());
    }

    @Test void trappedCrownsNeverDropOntoTheirOwnTopOrBackIntoTheSource() {
        var random=RandomSource.create(243);
        assertNull(AutumnLeaves.releaseFace(EnumSet.noneOf(Direction.class),0,0,random));
        assertNull(AutumnLeaves.releaseFace(EnumSet.of(UP),1,0,random));
        assertNull(AutumnLeaves.releaseFace(EnumSet.of(UP,WEST),1,0,random));
        assertEquals(NORTH,AutumnLeaves.releaseFace(EnumSet.of(UP,NORTH),1,0,random));
        assertEquals(DOWN,AutumnLeaves.releaseFace(EnumSet.of(UP,NORTH,DOWN),1,0,random));
    }

    @Test void aFreeEdgeFollowsWindAndBreaksTiesWithoutABiasToTheFirstAxis() {
        var random=RandomSource.create(243);
        var open=EnumSet.allOf(Direction.class);
        assertEquals(EAST,AutumnLeaves.releaseFace(open,1,.2,random));
        assertEquals(WEST,AutumnLeaves.releaseFace(open,-1,-.2,random));
        assertEquals(NORTH,AutumnLeaves.releaseFace(open,.2,-1,random));
        var diagonal=EnumSet.noneOf(Direction.class);
        var calm=EnumSet.noneOf(Direction.class);
        for(int i=0;i<128;i++) {
            diagonal.add(AutumnLeaves.releaseFace(open,1,1,random));
            calm.add(AutumnLeaves.releaseFace(open,0,0,random));
        }
        assertEquals(EnumSet.of(EAST,SOUTH),diagonal);
        assertEquals(EnumSet.complementOf(EnumSet.of(UP)),calm);
    }

    @Test void entireFallingParticleFitsInsideTheOpenNeighbor() {
        // FallingParticle.setSize receives up to 2 * .075 from the 26.3 leaf providers.
        // Its position is the center of the bottom face, including on the underside.
        var source=new BlockPos(-17,70,31);
        for(var face:EnumSet.complementOf(EnumSet.of(UP))) {
            var outside=source.relative(face);
            for(double a:new double[]{-1,1})for(double b:new double[]{-1,1}) {
                var point=AutumnLeaves.emissionPoint(source,face,a,b);
                double x=point.x()-outside.getX(),y=point.y()-outside.getY(),z=point.z()-outside.getZ();
                assertTrue(x>.075&&x<.925&&y>0&&y<.85&&z>.075&&z<.925,face+" "+point);
            }
        }
    }

    @Test void flightStartsAtItsOwnAngleAndMovesOncePerTick() {
        var drift = new LeafDrift.State();
        var flight = new WeatherVisuals.Flight() {
            int ticks;
            public void step() { ticks++; }
            public float roll() { return -.5F + ticks * .125F; }
            public double vx() { return ticks * .1; }
            public double vy() { return -.03; }
            public double vz() { return -.01; }
        };
        assertEquals(-.5F, RiverLeafParticle.advanceFlight(flight, drift));
        assertEquals(-.375F, flight.roll());
        assertEquals(.1, drift.vx);
        assertEquals(-.03, drift.vy);
        assertEquals(-.01, drift.vz);
        assertEquals(-.375F, RiverLeafParticle.advanceFlight(flight, drift));
        assertEquals(2, flight.ticks);
    }

    @Test void upstreamSeedingRespondsToPhysicalWindAndKeepsSeasonAndRateLimits() {
        for (double wind : new double[]{0, .075, .2, Double.NaN})
            assertEquals(0, RiverLeafDrift.galeSeed(true, wind, 0));
        assertEquals(0, RiverLeafDrift.galeSeed(false, .85, 0));
        assertEquals(.25, RiverLeafDrift.galeSeed(true, 10.5 / 20, 0), 1e-9);
        assertEquals(.8, RiverLeafDrift.galeSeed(true, 17.0 / 20, 1), 1e-9);
        assertEquals(1, RiverLeafDrift.galeSeed(true, 45.0 / 20, 0));
        assertEquals(0, RiverLeafDrift.autumnSeed(false, 1, .2, 0));
        assertEquals(.5, LeafDrift.seedWant(0, 1, 1));
        assertEquals(0, LeafDrift.seedWant(0, 1, 0));
    }

    @Test void narrowWaterImmediatelyBelowTheCrownIsCheckedFirst() {
        int[] probes = {0};
        assertTrue(AutumnLeaves.nearWater(-17, 70, 31, 0, 0, (x, z, lo, hi) -> {
            probes[0]++;
            assertEquals(64, lo);
            assertEquals(70, hi);
            return x == -17 && z == 31;
        }));
        assertEquals(1, probes[0]);
    }

    @Test void distantBankRaysRemainBoundedAndRejectDeepWater() {
        assertTrue(AutumnLeaves.nearWater(0, 70, 0, 1, 0, (x, z, lo, hi) -> x == 0 && z == -11));
        int[] probes = {0};
        assertFalse(AutumnLeaves.nearWater(0, 70, 0, 1, 0, (x, z, lo, hi) -> {
            probes[0]++;
            return lo <= 63 && 63 <= hi;
        }));
        assertEquals(17, probes[0]);
    }
}
