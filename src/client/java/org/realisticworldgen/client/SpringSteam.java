package org.realisticworldgen.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.fabric.WorldgenContent;

/** R231, R222. Steam over a hot spring AND over a geyser basin, anchored to the hot water itself. One ticker for both,
 *  because the vapour off a boiling pool in a sinter basin is the vapour off a pool in an onsen; the basin's eruptions
 *  draw their own steam and spray from the vent block, and this is everything quiet.
 *
 *  Two sources, each a block the decoration laid, read from the world rather than from any model: a POOL'S SURFACE, which
 *  lets up a steady wisp or two, and the WARM GROUND the spring keeps bare round it — the mat and the mineral crust, which
 *  are only ever laid where the water runs or has run — which lets up a rare faint one. A wisp is born a hand's breadth over
 *  the block's top face and rises from there, so steam is only ever seen leaving the water or the ground, and never hanging
 *  in open air: an ambient particle placed by the biome would be neither, and R231 asks for it anchored to the warm water.
 *
 *  DENSER IN COLD AIR, which is what R231 asks and what really happens: steam is the vapour the water gives off condensing
 *  when it meets air too cold to hold it, so a pool in Hokkaido smokes and the same pool in the tropics barely shows. The
 *  client has no planet model, so the cold is read from the one thing it does have at a block — whether the level would put
 *  snow there ({@link ClientLevel#getBiome}'s {@code coldEnoughToSnow}, which reads the biome's temperature and the height)
 *  — asked of the ground OUTSIDE the cluster, since the spring's own biome is warm by design and that is what melts the snow
 *  off its ground. In cold country the pools give {@link #COLD_WISPS} wisps a probe where warm country gives one.
 *
 *  Cheap and client-side, as {@link SulfurSteam} is, and its costs are the same: once a second it asks whether a hot springs
 *  biome is anywhere round the player, and while one is, it probes {@link #PROBES} random columns a tick within
 *  {@link #RADIUS} blocks, a heightmap read and two block reads each. Nothing scans a pool, and nothing runs at all when the
 *  player is not standing in or beside a cluster. */
final class SpringSteam {
    private SpringSteam() {}
    static final int RADIUS=24,PROBES=12,GATE=20;
    /** Wisps a probe raises off a pool where the air is cold enough to snow outside the cluster, against one where it is not. */
    static final int COLD_WISPS=3;
    private static int gate;
    private static boolean active,cold;

    static void tick(ClientLevel level) {
        var player=Minecraft.getInstance().player;
        if(player==null||player.level()!=level) return;
        var random=level.getRandom();
        int px=player.getBlockX(),py=player.getBlockY(),pz=player.getBlockZ();
        var pos=new BlockPos.MutableBlockPos();
        if(--gate<=0) {
            gate=GATE;active=false;
            for(int dz=-1;dz<=1&&!active;dz++) for(int dx=-1;dx<=1&&!active;dx++)
                active=warm(level.getBiome(pos.set(px+dx*RADIUS,py,pz+dz*RADIUS)));
            // The country ROUND the cluster, well past the biome's own warm patch: a spring's own biome never snows.
            cold=false;
            for(int dz=-1;dz<=1&&!cold;dz++) for(int dx=-1;dx<=1&&!cold;dx++) {
                if((dx|dz)==0) continue;
                pos.set(px+dx*96,py,pz+dz*96);
                var biome=level.getBiome(pos);
                cold=!warm(biome)&&biome.value().coldEnoughToSnow(pos,level.getSeaLevel());
            }
        }
        if(!active) return;
        var wind=PlumeWind.velocity(level,1.20);
        for(int i=0;i<PROBES;i++) {
            int x=px+random.nextInt(2*RADIUS+1)-RADIUS,z=pz+random.nextInt(2*RADIUS+1)-RADIUS;
            // R399: past the canopy, so a pool with a branch over it is still a pool.
            int surface=org.realisticworldgen.fabric.Heights.top(level,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);
            int wisps=wisps(level,pos,x,surface,z,random.nextFloat(),cold);
            for(int w=0;w<wisps;w++) level.addParticle(WorldgenContent.SPRING_STEAM,x+.25+random.nextDouble()*.5,
                    surface+1.05+random.nextDouble()*.2,z+.25+random.nextDouble()*.5,wind.x(),.02+random.nextDouble()*.02,wind.z());
        }
    }
    /** How many wisps leave the top of this column now: a wisp or a few off a pool's water, sometimes one off the warm crust
     *  round it, none off anything else. {@code chance} is a uniform draw and {@code cold} whether the country round the
     *  cluster would hold snow. */
    /** R231 and R222 together: the hot springs' own biome and the geyser basins', because a basin's pools and its wet
     *  sinter give off exactly what a spring's do and there is no sense in two tickers doing it. */
    private static boolean warm(net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome> biome) {
        return biome.is(WorldgenContent.HOT_SPRINGS_BIOME)||biome.is(org.realisticworldgen.fabric.GeyserContent.GEYSER_BASINS_BIOME);
    }
    static int wisps(ClientLevel level,BlockPos.MutableBlockPos pos,int x,int surface,int z,float chance,boolean cold) {
        var top=level.getBlockState(pos.set(x,surface,z));
        if(!level.getBlockState(pos.set(x,surface+1,z)).isAir()) return 0;
        boolean water=top.getFluidState().is(FluidTags.WATER);
        boolean crust=!water&&(top.is(net.minecraft.world.level.block.Blocks.CINNABAR)||top.is(net.minecraft.world.level.block.Blocks.SULFUR)||top.is(WorldgenContent.TRAVERTINE)
                ||top.is(org.realisticworldgen.fabric.GeyserContent.SILICEOUS_SINTER)
                ||top.is(net.minecraft.world.level.block.Blocks.CALCITE));
        if(!water&&!crust) return 0;
        if(!warm(level.getBiome(pos.set(x,surface,z)))) return 0;
        if(water) return cold?1+(int)(chance*COLD_WISPS):chance<.55?1:0;
        return chance<(cold?.14:.05)?1:0;
    }
}
