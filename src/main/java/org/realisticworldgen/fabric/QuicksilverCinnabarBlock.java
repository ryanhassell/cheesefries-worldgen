package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/** Quicksilver Cinnabar (design MERCURY-CAVES.md 4.2): vanilla cinnabar's matrix beaded with silver. A full block that
 *  mines and drops like cinnabar and glints: one call in eight, a vanilla {@code wax_off} sparkle (a small white star)
 *  rests with no velocity just outside a random face that borders air. The glint is client-only decoration, so nothing
 *  here runs on a server. The three tile variants are blockstate-level random models; this class knows none of them. */
public final class QuicksilverCinnabarBlock extends Block {
    /** One call in this many spawns a glint. */
    static final int GLINT_ONE_IN=8;

    public QuicksilverCinnabarBlock(Properties properties) {super(properties);}

    @Override public void animateTick(BlockState state,Level level,BlockPos pos,RandomSource random) {
        if(random.nextInt(GLINT_ONE_IN)!=0) return;
        var face=Direction.getRandom(random);
        if(!level.getBlockState(pos.relative(face)).isAir()) return;
        // just outside the face: the face centre pushed .05 out, spread over the face by up to .4 either way
        double x=pos.getX()+.5+face.getStepX()*.55+(face.getStepX()==0?(random.nextDouble()-.5)*.8:0);
        double y=pos.getY()+.5+face.getStepY()*.55+(face.getStepY()==0?(random.nextDouble()-.5)*.8:0);
        double z=pos.getZ()+.5+face.getStepZ()*.55+(face.getStepZ()==0?(random.nextDouble()-.5)*.8:0);
        level.addParticle(ParticleTypes.WAX_OFF,x,y,z,0,0,0);
    }
}
