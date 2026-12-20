package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import org.realisticworldgen.planet.WhaleFalls;

/** R319, R225. THE BODY ITSELF, while there is still something on it: the flesh stage of a whale fall.
 *
 *  <h2>The feast lasts, and it lasts by ageing rather than by a timer somewhere</h2>
 *  R319 asks for "a feast that lasts... for a long time, then a bone field". That is a change of state over a long
 *  stretch of play, and there are two honest ways to do it: a block entity counting ticks, or the world's own random
 *  tick. The random tick wins on every count -- it is what vanilla ages crops, leaves, ice and fire with, it costs
 *  nothing at all in a chunk nobody is in, and a fall on a sea floor a player has never visited is therefore not
 *  spending a single tick anywhere. So the block carries an {@link #AGE} it steps through, and the odds are worked out
 *  backwards from the days {@link WhaleFalls#FLESH_DAYS} asks for rather than picked:
 *  <pre>
 *  a block is random-ticked about 3 times in 4096 game ticks
 *  FLESH_DAYS days is FLESH_DAYS * 24000 ticks, over (AGE_MAX+1) steps
 *  so one step should take (FLESH_DAYS * 24000) / (AGE_MAX+1) ticks
 *  and the gate is that, times 3, over 4096                     -- which is {@link #DECAY_ODDS}
 *  </pre>
 *  The one consequence worth stating: a fall only ages while somebody is near enough to load it, exactly as a crop
 *  only grows while somebody is near enough to load it. A player who finds a fresh fall and camps on it watches it
 *  become a skeleton; a player who finds one and leaves comes back to the same feast. Both of those are right.
 *
 *  <h2>What it is made of</h2>
 *  Not stone, not wool and not any vanilla block: it is soft, it is dark, and it sits on the floor in the dark under
 *  forty metres of water. It breaks quickly and gives NOTHING, which is R319's own position stated in a loot table --
 *  "whaling is not a use" -- and is the reason a player who finds one has to get their value out of what lives on it.
 *
 *  It shines, faintly. There is no light down there and a fall a player swims straight past is not findable, so the
 *  bacteria on it are given the single lowest light level the game has. */
public final class WhaleFallBlock extends Block {
    /** How far through its flesh stage the body is: plump and whole at 0, a ragged scatter of tissue at {@link #AGE_MAX}. */
    public static final int AGE_MAX=7;
    public static final IntegerProperty AGE=IntegerProperty.create("age",0,AGE_MAX);
    /** One in this many random ticks steps the age (see the class note for where the number comes from). */
    public static final int DECAY_ODDS=Math.max(1,(int)Math.round(WhaleFalls.FLESH_DAYS*24000.0/(AGE_MAX+1)*3/4096));

    public WhaleFallBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(AGE,0));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(AGE);}
    @Override protected boolean isRandomlyTicking(BlockState state) {return true;}

    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        if(random.nextInt(DECAY_ODDS)!=0) return;
        age(level,pos,state);
    }
    /** ONE STEP ON, the single path the random tick and the hagfish (MORE FAUNA MF-B14) share: the age goes up one, and past
     *  {@link #AGE_MAX} what is left is bone. */
    public static void age(ServerLevel level,BlockPos pos,BlockState state) {
        int age=state.getValue(AGE);
        if(age<AGE_MAX) {level.setBlock(pos,state.setValue(AGE,age+1),2);return;}
        // STRIPPED. What is left is bone. (The sulfur-bacteria mat it used to grow on the sediment round it was removed with
        // the vent field's and the brine pool's.)
        level.setBlock(pos,WhaleFallBlocks.WHALE_BONE.defaultBlockState(),2);
    }

    /** The matter coming off it: a slow drift of particles rising into the dark, which is what makes a fall read as
     *  something still being eaten rather than as a dark block. Client side, near a player, and nowhere else. */
    @Override public void animateTick(BlockState state,Level level,BlockPos pos,RandomSource random) {
        if(random.nextInt(6)!=0||!level.getFluidState(pos.above()).is(FluidTags.WATER)) return;
        level.addParticle(net.minecraft.core.particles.BubbleColumnUpParticleOptions.HALF_POP,
                pos.getX()+random.nextDouble(),pos.getY()+1,pos.getZ()+random.nextDouble(),0,.02,0);
    }
}
