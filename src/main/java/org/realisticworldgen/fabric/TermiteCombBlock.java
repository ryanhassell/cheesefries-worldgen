package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/** R318, R274, R225. THE NURSERY: the fragile fungus comb in the base of a mound, which is what the mound is for. It is
 *  alive in one way (TM-2): a comb with air against it -- a hole an animal or a player tore -- seals the breach on a
 *  random tick, one in {@link TermiteLife#SEAL_ODDS}, by laying a scar ({@link TermiteScarBlock}) at REPAIR 0 in the air,
 *  which then heals the rest. About a game day after a hole opens it is still open and the comb shows; leave any comb in a
 *  mound and the mound heals itself, take every comb and it is dead clay for good. Everything else about it is as before:
 *  soft, papery, and it drops the termites. The rule is {@link TermiteLife#comb}. */
public final class TermiteCombBlock extends Block {
    public TermiteCombBlock(Properties properties) {super(properties);}
    @Override protected boolean isRandomlyTicking(BlockState state) {return true;}

    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        if(TermiteLife.comb(TermiteScarBlock.grid(level),pos.getX(),pos.getY(),pos.getZ(),random)==TermiteLife.Outcome.SEALED)
            MaterialSounds.get(level,BlockSoundSets.PACKED_MUD).placeSound().ifPresent(sound->
                    level.playSound(null,pos,sound,SoundSource.BLOCKS,.3F,1.2F));
    }
}
