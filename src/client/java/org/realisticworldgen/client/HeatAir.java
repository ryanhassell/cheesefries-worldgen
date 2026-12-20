package org.realisticworldgen.client;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.fabric.AtmosphereContent;
import org.realisticworldgen.fabric.WorldgenContent;
import java.util.ArrayList;
import java.util.List;

/** R371. What hot ground does to the air over it: embers off fresh lava, and shimmer over anything baking in the sun.
 *
 *  Two things, one survey, because both are answers to the same question about a column: how hot is the top of it. A
 *  block of lava or a fresh obsidian flow is hot enough to throw glowing crust into the air; sinter, black sand and bare
 *  desert rock are not, but in direct sun they are hot enough that the air over them rises fast enough to see. Nothing
 *  happens over either in the rain, and nothing happens over the second at night or under a roof, because the heat in it
 *  came from the sun and the sun has gone.
 *
 *  Embers are thrown from the lava's own surface and go out before they land, so nothing is ever left burning on the
 *  ground; the shimmer stands in the first block or two of air over the hot rock, which is where the density gradient
 *  that bends the light actually is. Neither lights anything, neither sets anything alight, and the hazard a player
 *  needs to respect -- the lava -- is the block itself, visible with or without any of this. */
final class HeatAir implements AirEffect {
    static final int RADIUS=22,PROBES=12,GATE=20;
    /** The sun must be at least this high for bare ground to bake. */
    static final double SUN=.25;

    private record Hot(double x,double y,double z,boolean lava) {}
    private final List<Hot> hot=new ArrayList<>();
    private final Air.SurveyClock clock=new Air.SurveyClock();
    private int gate;
    private double bake;

    @Override public String name() {return "heat in the air";}
    @Override public double cap() {return 30;}

    @Override public double want(Air.State s) {
        if(clock.changed(s)) {hot.clear();gate=0;}
        if(s.underwater) {hot.clear();return 0;}
        // How hard the sun is on bare ground: nothing at night, nothing under cloud, most at noon in the dry.
        bake=s.sunUp&&s.skyOpen?Math.clamp((s.sunY-SUN)/.6,0,1)*(1-s.rain)*Math.clamp(s.temperature/.9,0,1):0;
        if(s.level!=null&&--gate<=0) {gate=GATE;survey(s);}
        if(hot.isEmpty()) return 0;
        double want=0;
        for(var spot:hot) want+=weight(s,spot);
        return want;
    }
    private double weight(Air.State s,Hot spot) {
        double near=Air.fade(s.distance(spot.x,spot.y,spot.z),10,RADIUS+12);
        return near*(spot.lava?2.6*(1-s.rain):1.8*bake);
    }

    /** Which columns round the player are hot, and how. */
    private void survey(Air.State s) {
        hot.clear();
        var random=s.random;var pos=new BlockPos.MutableBlockPos();
        int px=s.player.getBlockX(),py=s.player.getBlockY(),pz=s.player.getBlockZ();
        for(int i=0;i<PROBES;i++) {
            int x=px+random.nextInt(2*RADIUS+1)-RADIUS,z=pz+random.nextInt(2*RADIUS+1)-RADIUS;
            int top=s.top(x,z);                                  // R399: past the canopy
            // A lava flow underground is below the heightmap's top, so a column near the player is also looked at at
            // their own height: that is what makes a lava tube's floor shimmer.
            for(int y:new int[]{top,py-1}) {
                var state=s.level.getBlockState(pos.set(x,y,z));
                if(!s.level.getBlockState(pos.set(x,y+1,z)).isAir()) continue;
                if(state.getFluidState().is(FluidTags.LAVA)||state.is(Blocks.MAGMA_BLOCK)) {
                    hot.add(new Hot(x+.5,y+1.02,z+.5,true));
                    break;
                }
                if(bake<=0) continue;
                // Ground the sun bakes: fresh volcanic rock, sinter and crust, black sand, and bare desert stone.
                boolean baked=state.is(Blocks.OBSIDIAN)||state.is(WorldgenContent.BANDED_OBSIDIAN)||state.is(Blocks.BASALT)
                        ||state.is(Blocks.SMOOTH_BASALT)||state.is(WorldgenContent.PUMICE)||state.is(WorldgenContent.IGNIMBRITE)
                        ||state.is(WorldgenContent.TRAVERTINE)||state.is(WorldgenContent.SAND_TUFA)||state.is(WorldgenContent.TUFA)
                        ||state.is(WorldgenContent.GYPSUM)||state.is(WorldgenContent.HALITE)||state.is(WorldgenContent.DRIED_MUD)
                        ||state.is(BlockTags.SAND)||state.is(Blocks.TERRACOTTA)||state.is(Blocks.SANDSTONE)
                        ||state.is(Blocks.RED_SANDSTONE)||state.is(Blocks.SMOOTH_SANDSTONE);
                if(!baked) continue;
                if(y!=top) continue;                  // baked ground needs the sky it is baked by
                hot.add(new Hot(x+.5,y+1.02,z+.5,false));
                break;
            }
        }
    }

    @Override public void emit(Air.State s,double share) {
        if(hot.isEmpty()||share<=0) return;
        double total=0;
        for(var spot:hot) total+=weight(s,spot);
        if(total<=0) return;
        var random=s.random;
        for(var spot:hot) {
            int count=Air.count(s,share*weight(s,spot)/total);
            for(int i=0;i<count;i++) {
                double x=spot.x+(random.nextDouble()-.5)*.9,z=spot.z+(random.nextDouble()-.5)*.9;
                if(spot.lava) {
                    double y=spot.y+random.nextDouble()*.3;
                    if(!Air.inSight(s,x,y,z)) continue;
                    Air.draw(s,AtmosphereContent.EMBER,x,y,z,
                            s.windX*1.5+(random.nextDouble()-.5)*.03,.5+.5*random.nextDouble(),
                            s.windZ*1.5+(random.nextDouble()-.5)*.03);
                } else {
                    // The shimmer sits in the first couple of blocks of air, which is where the gradient is.
                    double y=spot.y+random.nextDouble()*1.6;
                    if(!Air.inSight(s,x,y,z)) continue;
                    Air.draw(s,AtmosphereContent.SHIMMER,x,y,z,s.windX*.8,bake,s.windZ*.8);
                }
            }
        }
    }
}
