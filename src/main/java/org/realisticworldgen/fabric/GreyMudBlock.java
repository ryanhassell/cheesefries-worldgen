package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.sounds.BlockSoundSets;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;

/** R224. Grey mud: the cool grey, gas-charged mud a mud volcano brings up, which its cones, its tongues and its pools are
 *  made of. Vanilla mud is a dark brown river mud and stays honest for the wet hollows inside a field, packed mud is the dry
 *  brown stuff a builder makes, and clay is a smooth pale blue-grey: none of them is the grey of Gobustan, which is the one
 *  thing that makes the country read as itself (R225).
 *
 *  BUBBLING is the surface of a mud pool: the top block of the mud standing in a crater or in a salse, and nothing else. The
 *  gas that drives the whole landform is methane, and it comes out of a pool COLD — there is no steam, no boiling and no
 *  mineral ring, which is exactly what tells a mud volcano from the geyser basins of R223 at a glance. So a bubbling block
 *  throws up specks of its own mud as a bubble bursts, and now and then makes the wet slap that goes with it, and nothing
 *  else.
 *
 *  It costs the server nothing at all: this is {@link #animateTick}, which only the CLIENT calls, for a few hundred randomly
 *  chosen blocks in the box round the player each tick. A block that is not a pool surface reads one boolean out of its own
 *  state and returns; a pool surface is visited about once in fifty ticks and throws one to three particles two times in
 *  three. There is no scan of a field, no block entity, no ticking anywhere, and a field the player is not standing in does
 *  nothing whatever. */
public final class GreyMudBlock extends Block {
    /** Whether this block is the surface of a mud pool. */
    public static final BooleanProperty BUBBLING=BooleanProperty.create("bubbling");
    public GreyMudBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(BUBBLING,false));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(BUBBLING);}
    @Override public void animateTick(BlockState state,Level level,BlockPos pos,RandomSource random) {
        if(!state.getValue(BUBBLING)||random.nextInt(3)!=0) return;
        // Nothing rises out of a pool with a block sitting on it.
        if(!level.getBlockState(pos.above()).isAir()) return;
        int specks=1+random.nextInt(3);
        for(int i=0;i<specks;i++) {
            // A bubble bursting: a spatter of the pool's own mud, thrown up a little and falling back.
            double dx=(random.nextDouble()-.5)*.7,dz=(random.nextDouble()-.5)*.7;
            level.addParticle(new BlockParticleOption(ParticleTypes.BLOCK,state),pos.getX()+.5+dx,pos.getY()+1.02,pos.getZ()+.5+dz,
                    dx*.12,.09+random.nextDouble()*.11,dz*.12);
        }
        if(random.nextInt(9)==0) MaterialSounds.get(level,BlockSoundSets.MUD).placeSound().ifPresent(sound->
                level.playLocalSound(pos.getX()+.5,pos.getY()+1,pos.getZ()+.5,sound.value(),
                        SoundSource.BLOCKS,.18F+random.nextFloat()*.16F,.55F+random.nextFloat()*.2F,false));
    }
}
