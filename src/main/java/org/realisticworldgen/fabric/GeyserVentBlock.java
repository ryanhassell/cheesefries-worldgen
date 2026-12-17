package org.realisticworldgen.fabric;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.Geysers;

/** R222, R231. A geyser's vent: the orifice in the crest of a geyserite cone in a basin, and the one spring that erupts
 *  in the rare hot spring cluster that has one. ONE BLOCK IN BOTH PLACES — the eruption is the block's, so a geyser is
 *  the same thing wherever it is put, and R231's clusters get one by laying this and nothing else.
 *
 *  THE CYCLE IS A CLOCK, NOT A TICK. A geyser erupts on a period of its own — quiet for three quarters of a minute to
 *  three minutes, then a jet for two and a half to seven and a half seconds — and the whole of that cycle is
 *  {@link Geysers#erupting}, a pure function of the vent's own block position and the world's time. So there is no block
 *  entity, no saved field, no synchronised block state, no scheduled tick and no scan: the server spends NOTHING on a
 *  geyser, whether it is erupting or quiet, and the client works out what a vent is doing the moment it looks at one.
 *  Every client agrees with every other and with the server because they all read the same clock.
 *
 *  THE JET IS WATER, AND IT FALLS BACK, and the client's GeyserJet draws it every tick while it is up: a throat throws
 *  real drops at the speed the plume's height implies and gravity does the rest, so the column stands because drops
 *  leave faster than the ones above them fall, and collapses from the bottom up when the throat stops feeding it. What
 *  this block draws is the QUIET: a wisp or two of R231's own steam off the throat between eruptions, in animateTick,
 *  on the budget the tufa vent and the black smoker use ({@link TufaVentBlock}, {@link SulfideVentBlock}).
 *
 *  IT COSTS NOTHING WHEN NOBODY IS THERE. Both halves are the client's alone: animateTick is only ever called for
 *  blocks near a player, and the jet's ticker does one biome read a second until a basin is actually near. No server
 *  anywhere spends a tick on any of it.
 *
 *  THE ONE THING THE SERVER DOES it does only when something is already standing on the orifice: {@link #stepOn} asks
 *  the clock whether the vent is erupting under that foot, and if it is, boiling water burns. That is a read of two
 *  doubles on a movement that has happened anyway; no entity anywhere is searched for.
 *
 *  Broken it drops plain sinter; with Silk Touch, the vent. */
public final class GeyserVentBlock extends Block {
    /** How far up the air over an orifice the jet is allowed to reach: the walk that finds the roof over the vent stops
     *  here, so a vent under a ledge or in a cave throws no higher than the rock above it. */
    static final int SOW=24;
    /** Drops thrown per visit at the height of an eruption, and wisps of steam torn off the top of the column. */
    static final int DROPS=26,WISPS=5;
    public GeyserVentBlock(Properties properties) {super(properties);}

    @Override public void animateTick(BlockState state,Level level,BlockPos pos,RandomSource random) {
        // Quiet only. The throat steams between eruptions, a wisp at a time, so a cone is visibly hot when nothing is
        // happening; the JET is drawn every tick by the client's GeyserJet, because animateTick visits a given block
        // about once in fifty ticks and an eruption lasting fifty would have been two puffs instead of a column.
        if(!level.getBlockState(pos.above()).isAir()) return;
        if(Geysers.erupting(pos.getX(),pos.getY(),pos.getZ(),level.getGameTime())>=0) return;
        for(int i=random.nextInt(3);i>0;i--)
            level.addParticle(WorldgenContent.SPRING_STEAM,pos.getX()+.35+random.nextDouble()*.3,
                    pos.getY()+1.05+random.nextDouble()*1.6,pos.getZ()+.35+random.nextDouble()*.3,0,.02+random.nextDouble()*.02,0);
    }

    /** Boiling water, but only while the vent is actually erupting under the foot that stepped on it. */
    @Override public void stepOn(Level level,BlockPos pos,BlockState state,Entity entity) {
        if(!entity.isSteppingCarefully()&&entity instanceof LivingEntity
                &&Geysers.erupting(pos.getX(),pos.getY(),pos.getZ(),level.getGameTime())>=0)
            entity.hurt(level.damageSources().hotFloor(),2);
        super.stepOn(level,pos,state,entity);
    }
}
