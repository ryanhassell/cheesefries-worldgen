package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.*;

/** LB-4. Block-stage exclusions shared by land boulder placement and the locator.
 *  Both install this table before asking the model for a site.
 *
 *  Not listed, on purpose: walrus furrows (laid on the frozen sea floor, a body is refused at the sea), tiankeng rims (a biome claim,
 *  {@code LandBoulders.claimed}), and the river-head seeps (their plans are bound to a generator instance and sit on channel ground, which the
 *  host rule refuses within 2.5 blocks of the channel). Landmark columns and every feature below are pure reads of the planet model. */
final class LandBoulderRefusals {
    private LandBoulderRefusals() {}
    private static boolean installed;
    /** Seam tests can disable the block-stage exclusions. */
    static volatile boolean enabled=true;

    static synchronized void install() {
        if(installed) return;
        installed=true;
        LandBoulders.exclude("beaver-colony",LandBoulderRefusals::beaverColony);
        LandBoulders.exclude("otter-holt",LandBoulderRefusals::otterHolt);
        LandBoulders.exclude("termite-mound",LandBoulderRefusals::termiteMound);
        LandBoulders.exclude("landmark",LandBoulderRefusals::landmark);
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
