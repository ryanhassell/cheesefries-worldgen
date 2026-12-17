package org.realisticworldgen.client;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.fabric.AtmosphereContent;
import org.realisticworldgen.fabric.WorldgenContent;
import java.util.ArrayList;
import java.util.List;

/** R371. Will-o'-the-wisps over the peat bogs, on still nights.
 *
 *  Rotting peat under standing water makes methane, methane finds its way up through the moss, and on a night with no
 *  wind to blow it away it burns -- pale, low, a hand or two over the wettest ground, going out and coming back a few
 *  paces off. That is both the real mechanism and the folklore the bogs have earned, and the mod should not have to
 *  choose between them because they are the same thing.
 *
 *  WHERE. Not "in the bog biome": on the WETTEST GROUND in it, which is a thing the client can read directly. A sweep
 *  probes columns round the player and keeps the ones whose surface is standing water or sphagnum with water beside it,
 *  in a bog, under open sky. A player who walks the dry hummocks sees the wisps out over the pools, which is where they
 *  belong, and a bog the player has drained has none.
 *
 *  WHEN. At night, because a pale flame in daylight is nothing; in STILL air, because that is when marsh gas stands
 *  long enough over the ground to light at all, and the wind {@link AirWind} carries is what decides it; and not in
 *  rain. The same three conditions are why a player who sees them once may walk the same bog for a week without seeing
 *  them again, which is exactly the reputation they have.
 *
 *  WANDERING. A wisp is a SITE that lives for a few seconds and then moves: while it is alight the effect throws a run
 *  of {@link WispParticle} flickers at it, and when its time runs out it goes out and another lights somewhere else on
 *  the wet ground. At most {@link #WISPS} burn at once however big the bog is, so a bog is never a runway of lights. */
final class MarshGas implements AirEffect {
    static final int RADIUS=26,PROBES=10,WISPS=4;
    /** How long one wisp burns before it goes out and another lights elsewhere. */
    static final int SHORTEST=30,LONGEST=110;
    /** Wind above which the gas is carried off before it can light. */
    static final double STILL=.020;
    /** Sky light at which the night is dark enough for a pale flame to show. */
    static final int DARK=7;

    /** One patch of wet ground a wisp can stand on. */
    private record Wet(int x,double y,int z) {}
    /** One wisp: where it burns, until when, and how green its flame is. */
    private static final class Wisp {double x,y,z;long out;double heat;}

    private final List<Wet> wet=new ArrayList<>();
    private final List<Wisp> wisps=new ArrayList<>();
    private int gate;

    @Override public String name() {return "will-o'-the-wisps";}
    @Override public double cap() {return 14;}

    @Override public double want(Air.State s) {
        if(!s.nearby(Air.PEAT_BOG)||s.underwater) {wet.clear();wisps.clear();return 0;}
        // Night, still air, no rain. All three, or nothing.
        if(s.night<.75F||s.wind>STILL||s.rain>.05F) {wisps.clear();return 0;}
        probe(s);
        if(wet.isEmpty()) {wisps.clear();return 0;}
        wisps.removeIf(w->s.time>w.out);
        while(wisps.size()<WISPS&&s.random.nextFloat()<.10F) light(s);
        if(wisps.isEmpty()) return 0;
        double want=0;
        for(var wisp:wisps) {
            double near=Air.fade(s.distance(wisp.x,wisp.y,wisp.z),14,RADIUS+14);
            want+=1.6*near*(.4+.6*wisp.heat);
        }
        return want;
    }

    /** A few random columns a tick: the wet ground the gas comes up through. */
    private void probe(Air.State s) {
        if(--gate>0&&!wet.isEmpty()) return;
        gate=10;
        wet.clear();
        var random=s.random;var pos=new BlockPos.MutableBlockPos();
        int px=s.player.getBlockX(),pz=s.player.getBlockZ();
        for(int i=0;i<PROBES*3;i++) {
            int x=px+random.nextInt(2*RADIUS+1)-RADIUS,z=pz+random.nextInt(2*RADIUS+1)-RADIUS;
            int top=s.top(x,z);            // R399: past the canopy
            pos.set(x,top,z);
            if(!s.level.getBiome(pos).is(Air.PEAT_BOG)) continue;
            if(s.level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK,pos.set(x,top+1,z))>DARK) continue;
            var state=s.level.getBlockState(pos.set(x,top,z));
            boolean water=state.getFluidState().is(FluidTags.WATER);
            boolean moss=state.is(WorldgenContent.SPHAGNUM_MOSS)||state.is(WorldgenContent.RED_SPHAGNUM)
                    ||state.is(WorldgenContent.PEAT);
            if(!water&&!moss) continue;
            // Moss only counts where there is water beside it: the gas comes up through the wet, and a dry hummock in
            // the middle of a bog is the one place a wisp does not stand.
            if(!water) {
                boolean beside=false;
                for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1},{2,0},{-2,0},{0,2},{0,-2}})
                    if(s.level.getFluidState(pos.set(x+d[0],top,z+d[1])).is(FluidTags.WATER)) {beside=true;break;}
                if(!beside) continue;
            }
            wet.add(new Wet(x,top+1.0,z));
            if(wet.size()>=PROBES) break;
        }
    }

    /** Light a new wisp somewhere on the wet ground, away from the ones already burning. */
    private void light(Air.State s) {
        var spot=wet.get(s.random.nextInt(wet.size()));
        for(var wisp:wisps) if(Math.abs(wisp.x-spot.x)<4&&Math.abs(wisp.z-spot.z)<4) return;
        var wisp=new Wisp();
        wisp.x=spot.x+.5+(s.random.nextDouble()-.5)*.7;
        wisp.z=spot.z+.5+(s.random.nextDouble()-.5)*.7;
        wisp.y=spot.y+.12+s.random.nextDouble()*.28;
        wisp.out=s.time+SHORTEST+s.random.nextInt(LONGEST-SHORTEST);
        wisp.heat=.35+s.random.nextDouble()*.65;
        wisps.add(wisp);
    }

    @Override public void emit(Air.State s,double share) {
        if(wisps.isEmpty()||share<=0) return;
        double each=share/wisps.size();
        var random=s.random;
        for(var wisp:wisps) {
            int count=Air.count(s,each);
            for(int i=0;i<count;i++) {
                double x=wisp.x+(random.nextDouble()-.5)*.28,z=wisp.z+(random.nextDouble()-.5)*.28;
                double y=wisp.y+random.nextDouble()*.12;
                if(!Air.inSight(s,x,y,z)) continue;
                Air.draw(s,AtmosphereContent.WISP,x,y,z,
                        (random.nextDouble()-.5)*.004,wisp.heat,(random.nextDouble()-.5)*.004);
            }
            // A wisp drifts a little while it burns, which is what makes a player follow one.
            wisp.x+=(random.nextDouble()-.5)*.02;wisp.z+=(random.nextDouble()-.5)*.02;
        }
    }
}
