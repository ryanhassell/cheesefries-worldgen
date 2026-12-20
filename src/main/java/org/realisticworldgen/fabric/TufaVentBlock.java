package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/** R229. A tufa vent: a spring coming up through a soda lake's bed.
 *
 *  Its own block, laid by the decoration at the foot of a tower whose spring still runs ({@code TufaTowers.vent}) and
 *  on the bare bed where a spring rises with no tower over it ({@code TufaTowers.bedVent}); it shows the spring the way a diver sees one: a stream of bubbles rising from the bed
 *  beside the tower it is building. Particles only, never a bubble column block, so nothing pushes a swimmer, and
 *  entirely client-side through animateTick, which the client calls for a few hundred random blocks near the player a
 *  tick: a single block is visited about once in fifty ticks, costs one boolean read and one fluid read when it is not
 *  under water, and in water lets a handful of bubbles up. The bubbles are vanilla's bubble column particles, which
 *  rise about half a block a second, live two to ten seconds and burst at the surface or on anything that is not
 *  water, so each visit sows them up the water above the vent rather than only at the bed, and the stream reads as
 *  continuous instead of a puff every few seconds that dies a block up. A vent out of the water is still.
 *
 *  A vent's top face is a pale collar of fresh tufa round a dark orifice, its sides tufa. Broken, it drops plain tufa;
 *  with Silk Touch it drops the vent. */
public final class TufaVentBlock extends Block {
    /** Blocks of water above the vent the bubbles are sown through. Deeper, a diver sees the stream leave the bed and
     *  the surface does not; the surface of a shallow vent boils. */
    static final int SOW=7;
    public TufaVentBlock(Properties properties) {super(properties);}
    @Override public void animateTick(BlockState state,Level level,BlockPos pos,RandomSource random) {
        var above=new BlockPos.MutableBlockPos(pos.getX(),pos.getY()+1,pos.getZ());
        if(!level.getFluidState(above).is(FluidTags.WATER)) return;
        int depth=1;
        while(depth<SOW&&level.getFluidState(above.setY(pos.getY()+1+depth)).is(FluidTags.WATER)) depth++;
        int bubbles=3+random.nextInt(3);
        for(int i=0;i<bubbles;i++) {
            // Most of the stream near the orifice, thinning upward, and a narrow plume that spreads a little as it rises.
            double up=depth*random.nextDouble()*random.nextDouble(),spread=.12+.05*up;
            level.addParticle(net.minecraft.core.particles.BubbleColumnUpParticleOptions.HALF_POP,pos.getX()+.5+(random.nextDouble()-.5)*2*spread,pos.getY()+1.05+up,
                    pos.getZ()+.5+(random.nextDouble()-.5)*2*spread,0,.04,0);
        }
        if(random.nextInt(40)==0) level.playLocalSound(pos.getX()+.5,pos.getY()+1,pos.getZ()+.5,SoundEvents.BUBBLE_COLUMN_UPWARDS_AMBIENT,
                SoundSource.BLOCKS,.15F+random.nextFloat()*.15F,.9F+random.nextFloat()*.15F,false);
    }
}
