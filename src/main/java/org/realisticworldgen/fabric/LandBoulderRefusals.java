package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.*;

/** LB-4 (BOULDERS.md 2.3). The NOT-ANOTHER-FEATURE table of the land boulders: the block-stage features that claim no biome, each refused by its own
 *  pure predicate (never by reading their blocks), one line each, so a new feature adds one line. The lines live here in the fabric package, not in
 *  the pure site law, so a planet-only test (the LB-1 windows) never builds a bear den siting; the chunk stage and the locate kind both call
 *  {@link #install()} before they ask for a site, which makes the site list identical from every caller that can lay or find a body.
 *
 *  Not listed, on purpose: walrus furrows (laid on the frozen sea floor, a body is refused at the sea), tiankeng rims (a biome claim,
 *  {@code LandBoulders.claimed}), and the river-head seeps (their plans are bound to a generator instance and sit on channel ground, which the
 *  host rule refuses within 2.5 blocks of the channel). Landmark columns and every feature below are pure reads of the planet model. */
final class LandBoulderRefusals {
    private LandBoulderRefusals() {}
    private static boolean installed;
    /** Tests of the seams switch the table off for the planets they build themselves, so a unit test does not site the bear dens of every planet it makes; always true in the game. */
    static volatile boolean enabled=true;

    /** Blocks past a den mouth a body may not stand: the carve (PlanetChunkGenerator.carveBearDens) runs after this stage and would open the body. */
    static final int DEN_MOUTH=6;

    static synchronized void install() {
        if(installed) return;
        installed=true;
        LandBoulders.exclude("bear-den-mouth",LandBoulderRefusals::denMouth);
        LandBoulders.exclude("beaver-colony",LandBoulderRefusals::beaverColony);
        LandBoulders.exclude("otter-holt",LandBoulderRefusals::otterHolt);
        LandBoulders.exclude("termite-mound",LandBoulderRefusals::termiteMound);
        LandBoulders.exclude("landmark",LandBoulderRefusals::landmark);
    }

    /** A den mouth within {@link #DEN_MOUTH} blocks of the body's edge. The dens of the chunk and its eight neighbours (the reach is under a chunk). */
    static boolean denMouth(PlanetModel model,LandBoulders.Kind kind,int x,int z,int width) {
        if(!enabled) return false;
        var dens=BearDens.of(model);
        double reach=DEN_MOUTH+width/2.0+1;
        int cx=Math.floorDiv(x,16),cz=Math.floorDiv(z,16);
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++)
            for(var den:dens.in((cx+dx)*16,(cz+dz)*16)) if(Math.hypot(den.mouthX-x,den.mouthZ-z)<=reach) return true;
        return false;
    }
    /** Any beaver colony (dam, pond and lodge) whose footprint box meets the body's box inflated by 3. */
    static boolean beaverColony(PlanetModel model,LandBoulders.Kind kind,int x,int z,int width) {
        if(!enabled) return false;
        int r=LandBoulders.half(width)+3;
        return !BeaverColonies.of(model).near(x-r,z-r,x+r,z+r).isEmpty();
    }
    /** An otter holt (its bank mouth and its slide) within the body's half width + 6 blocks. */
    static boolean otterHolt(PlanetModel model,LandBoulders.Kind kind,int x,int z,int width) {
        if(!enabled) return false;
        int r=LandBoulders.half(width)+6;
        return !OtterHolts.of(model).near(x-r,z-r,x+r,z+r).isEmpty();
    }
    /** A termite mound whose apron meets the body's box inflated by 2. */
    static boolean termiteMound(PlanetModel model,LandBoulders.Kind kind,int x,int z,int width) {
        if(!enabled) return false;
        int r=LandBoulders.half(width)+2;
        return !TermiteMounds.of(model).near(x-r,z-r,x+r,z+r).isEmpty();
    }
    /** A landmark's FOOTPRINT (r&lt;1, {@link Landmarks#inFootprint}, not the padded square stamp {@code site(cell)}) at the body's centre or at four points of
     *  its rim (a landmark lays its own columns and terrain). */
    static boolean landmark(PlanetModel model,LandBoulders.Kind kind,int x,int z,int width) {
        if(!enabled) return false;
        int r=LandBoulders.half(width);
        int[][] at={{0,0},{r,0},{-r,0},{0,r},{0,-r}};
        for(var d:at) {
            var p=model.grid.facePoint(x+d[0],z+d[1]);
            double gx=(p.u()+1)*model.grid.n*.5-.5,gz=(p.v()+1)*model.grid.n*.5-.5;
            int cell=model.grid.index(p.face(),(int)Math.round(gx),(int)Math.round(gz));
            if(model.landmarks.inFootprint(cell,gx,gz)) return true;
        }
        return false;
    }
}
