package org.realisticworldgen.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.fabric.WorldgenContent;

final class AlkaliFlies {
    private AlkaliFlies() {}
    static final int RADIUS=22,PROBES=14,GATE=20;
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
                active=WorldgenContent.sodaLakeBiome(level.getBiome(pos.set(px+dx*RADIUS,py,pz+dz*RADIUS)));
        }
        if(!active) return;
        int probes=level.isDarkOutside()?PROBES/4:PROBES;
        for(int i=0;i<probes;i++) {
            int x=px+random.nextInt(2*RADIUS+1)-RADIUS,z=pz+random.nextInt(2*RADIUS+1)-RADIUS;
            // R399: past the canopy, so a pool with a branch over it is still a pool.
            int surface=org.realisticworldgen.fabric.Heights.top(level,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);
            if(!waterline(level,pos,x,surface,z)) continue;
            int swarm=2+random.nextInt(4);
            for(int f=0;f<swarm;f++) level.addParticle(WorldgenContent.ALKALI_FLY,x+.1+random.nextDouble()*.8,
                    surface+.95+random.nextDouble()*.35,z+.1+random.nextDouble()*.8,0,0,0);
        }
    }
    /** Is the column's top block the water surface of a soda lake at its shore: at most two deep, dry natural ground within
     *  two blocks, and open above? */
    static boolean waterline(ClientLevel level,BlockPos.MutableBlockPos pos,int x,int surface,int z) {
        pos.set(x,surface,z);
        if(!level.getFluidState(pos).is(FluidTags.WATER)||!level.getBlockState(pos.set(x,surface+1,z)).isAir()) return false;
        if(level.getFluidState(pos.set(x,surface-1,z)).is(FluidTags.WATER)&&level.getFluidState(pos.set(x,surface-2,z)).is(FluidTags.WATER)) return false;
        if(!WorldgenContent.sodaLakeBiome(level.getBiome(pos.set(x,surface,z)))) return false;
        for(int k=1;k<=2;k++) for(int d=0;d<8;d++) {
            int dx=DX[d]*k,dz=DZ[d]*k;
            var at=level.getBlockState(pos.set(x+dx,surface,z+dz));
            if(!at.getFluidState().isEmpty()) continue;
            if(ground(at)) return true;
            // Ground level with the water: the block at the surface is open and the one below it is the shore.
            if(at.isAir()&&ground(level.getBlockState(pos.set(x+dx,surface-1,z+dz)))) return true;
        }
        return false;
    }
    private static final int[] DX={1,-1,0,0,1,1,-1,-1},DZ={0,0,1,-1,1,-1,1,-1};
    /** Shore ground: anything solid but a tufa tower, which stands in the water and is not the lake's edge. */
    private static boolean ground(BlockState state) {
        return WorldgenContent.blocksMotion(state)&&state.getFluidState().isEmpty()&&!state.is(WorldgenContent.TUFA)&&!state.is(WorldgenContent.SAND_TUFA);
    }
}
