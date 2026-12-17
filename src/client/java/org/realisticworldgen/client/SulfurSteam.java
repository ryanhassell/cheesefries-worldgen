package org.realisticworldgen.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.fabric.WorldgenContent;

final class SulfurSteam {
    private SulfurSteam() {}
    static final int RADIUS=24,PROBES=12,GATE=20;
    private static int gate;
    private static boolean active;

    static void tick(ClientLevel level) {
        var player=Minecraft.getInstance().player;
        if(player==null||player.level()!=level) return;
        var random=level.getRandom();
        int px=player.getBlockX(),py=player.getBlockY(),pz=player.getBlockZ();
        var pos=new BlockPos.MutableBlockPos();
        if(--gate<=0) {
            gate=GATE;active=false;
            for(int dz=-1;dz<=1&&!active;dz++) for(int dx=-1;dx<=1&&!active;dx++)
                active=hot(level.getBiome(pos.set(px+dx*RADIUS,py,pz+dz*RADIUS)));
        }
        if(!active) return;
        var wind=PlumeWind.velocity(level,1.35);
        for(int i=0;i<PROBES;i++) {
            int x=px+random.nextInt(2*RADIUS+1)-RADIUS,z=pz+random.nextInt(2*RADIUS+1)-RADIUS;
            // R399: past the canopy, so a pool with a branch over it is still a pool.
            int surface=org.realisticworldgen.fabric.Heights.top(level,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);
            int wisps=wisps(level,pos,x,surface,z,random.nextFloat());
            for(int w=0;w<wisps;w++) level.addParticle(WorldgenContent.SULFUR_STEAM,x+.3+random.nextDouble()*.4,
                    surface+1.05+random.nextDouble()*.2,z+.3+random.nextDouble()*.4,wind.x(),w==0?.035:.02+random.nextDouble()*.03,wind.z());
        }
    }
    /** How many wisps leave the top of this column now: a few from an orifice, sometimes one from pool water or hot crust,
     *  none from anything else. {@code chance} is a uniform draw. */
    /** R440. The biomes whose fumaroles steam: the sulfur flats, and a volcano's crater and a caldera, whose fumaroles are
     *  the same orifice of potent sulfur. */
    static boolean hot(net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome> biome) {
        return biome.is(WorldgenContent.SULFUR_FLATS_BIOME)||biome.is(org.realisticworldgen.fabric.VolcanoContent.VOLCANO_BIOME)
                ||biome.is(org.realisticworldgen.fabric.VolcanoContent.CALDERA_BIOME)||biome.is(org.realisticworldgen.fabric.VolcanoContent.CRATER_LAKE_BIOME);
    }
    static int wisps(ClientLevel level,BlockPos.MutableBlockPos pos,int x,int surface,int z,float chance) {
        var top=level.getBlockState(pos.set(x,surface,z));
        if(!level.getBlockState(pos.set(x,surface+1,z)).isAir()) return 0;
        boolean orifice=top.is(Blocks.POTENT_SULFUR);
        boolean water=!orifice&&top.getFluidState().is(FluidTags.WATER);
        boolean crust=!orifice&&!water&&(top.is(Blocks.SULFUR)||top.is(WorldgenContent.GYPSUM));
        if(!orifice&&!water&&!crust) return 0;
        if(!hot(level.getBiome(pos.set(x,surface,z)))) return 0;
        if(orifice) return 3+(int)(chance*3);
        if(water) return chance<.5?1:0;
        return chance<.08?1:0;
    }
}
