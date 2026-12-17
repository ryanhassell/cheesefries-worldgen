package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/** R216. A black smoker's orifice: the crown of an active chimney, where the vent fluid leaves it.
 *
 *  Its own block, laid by the decoration only at the crown of an active chimney's stem and of each of its candelabra arms
 *  ({@code HydrothermalVents.orifices}), so smoke is never seen anywhere but leaving a chimney. The smoke is the vent's black
 *  plume ({@link WorldgenContent#VENT_SMOKE}), drawn client-side through animateTick as the tufa vent's bubbles are
 *  ({@link TufaVentBlock}): the client calls it for a few hundred random blocks near the player a tick, so one orifice is
 *  visited about once in forty ticks, which is the rate limit, and each visit sows a plume up the water over the orifice,
 *  densest at the lip and thinning upward, rather than a puff at the lip, so the stream reads as continuous. Each visit also
 *  lets a few specks of warm shimmer ({@link WorldgenContent#VENT_SHIMMER}) off the lip. Nothing on the server, no bubble
 *  column, nothing that pushes a swimmer. An orifice out of the water is still.
 *
 *  Its top face is the throat in a rim of white anhydrite, its sides the chimney's sulfide. Broken, it drops sulfide; with
 *  Silk Touch it drops the vent. */
public final class SulfideVentBlock extends Block {
    /** Blocks of water over the orifice the plume is sown through. A real plume rises hundreds of metres; this is what a diver
     *  near the chimney sees of it before the water's own fog takes it. */
    static final int SOW=16;
    public SulfideVentBlock(Properties properties) {super(properties);}
    @Override public void animateTick(BlockState state,Level level,BlockPos pos,RandomSource random) {
        var above=new BlockPos.MutableBlockPos(pos.getX(),pos.getY()+1,pos.getZ());
        if(!level.getFluidState(above).is(FluidTags.WATER)) return;
        int depth=1;
        while(depth<SOW&&level.getFluidState(above.setY(pos.getY()+1+depth)).is(FluidTags.WATER)) depth++;
        int puffs=9+random.nextInt(5);
        for(int i=0;i<puffs;i++) {
            // Most of the plume near the orifice, where it is dense and narrow; it spreads as it rises.
            double up=depth*Math.pow(random.nextDouble(),1.7),spread=.08+.045*up;
            level.addParticle(WorldgenContent.VENT_SMOKE,pos.getX()+.5+(random.nextDouble()-.5)*2*spread,pos.getY()+1.02+up,
                    pos.getZ()+.5+(random.nextDouble()-.5)*2*spread,up,.06+.04*random.nextDouble(),0);
        }
        for(int i=random.nextInt(3);i>0;i--)
            level.addParticle(WorldgenContent.VENT_SHIMMER,pos.getX()+.5+(random.nextDouble()-.5)*1.4,pos.getY()+1.1+random.nextDouble()*.8,
                    pos.getZ()+.5+(random.nextDouble()-.5)*1.4,0,.02,0);
        if(random.nextInt(30)==0) level.playLocalSound(pos.getX()+.5,pos.getY()+1,pos.getZ()+.5,SoundEvents.BUBBLE_COLUMN_UPWARDS_AMBIENT,
                SoundSource.BLOCKS,.25F+random.nextFloat()*.15F,.5F+random.nextFloat()*.1F,false);
    }
}
