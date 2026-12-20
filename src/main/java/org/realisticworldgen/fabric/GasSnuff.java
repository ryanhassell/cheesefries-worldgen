package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.realisticworldgen.planet.VolcanicGas;

/** VOLCANOES-V2 2.16 "Flame-out (a clue)": carbon dioxide puts a flame out, and real flames die near 15 to 17 percent CO2,
 *  so where the volcanic CO2 is at least {@link #THRESHOLD} a torch, lantern, candle or campfire the player puts down does
 *  not stay lit. It is a clue and not a punishment: nothing is damaged, the player sees a fizz and a puff of smoke and
 *  keeps the torch.
 *
 *  <p>The rule is the pure half here; the world half ({@link #placed}, {@link #ignitionBlocked}) only reads the gas and
 *  carries the verdict out. Three kinds of block, all in the tag {@link #TAG}: a block with a {@code lit} property that
 *  is lit (candle, campfire, candle cake) goes to {@code lit=false}; any other member (torch, wall torch, soul and copper
 *  torch, lantern) is removed and drops itself; a member that is not lit is left alone. Fire and soul fire are never
 *  placed because the flint and steel and the fire charge are stopped before they act.
 *
 *  <p>Only the carbon dioxide counts ({@link VolcanicGas#co2}), never the sulfur haze at the fumaroles: the haze is a gas
 *  that stings and does not smother a flame, and a fumarole is not a closed hollow. No block is written by an eruption
 *  here, only by the player's own placement, so this does not go through the eruption write policy.
 *
 *  <p>A creative player's torch is removed without a drop (creative placement never costs an item, so a drop would be a free
 *  copy). Server only: the client has no gas field and its prediction is corrected by the server. */
public final class GasSnuff {
    private GasSnuff() {}
    /** The CO2 concentration at which a flame goes out. */
    public static final double THRESHOLD=.2;
    /** {@code #realistic_worldgen:gas_snuffs}: the blocks a CO2 pool puts out. */
    public static final TagKey<Block> TAG=TagKey.create(Registries.BLOCK,Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"gas_snuffs"));

    public enum Outcome {NONE,UNLIGHT,BREAK}

    /** What the gas does to a block. {@code tagged}: whether the state is in {@link #TAG} (a tag cannot be bound in a plain
     *  bootstrap, so the caller reads it). Pure. */
    public static Outcome outcome(boolean tagged,BlockState state,double co2) {
        if(!tagged||co2<THRESHOLD) return Outcome.NONE;
        if(state.hasProperty(BlockStateProperties.LIT)) return state.getValue(BlockStateProperties.LIT)?Outcome.UNLIGHT:Outcome.NONE;
        return Outcome.BREAK;
    }

    /** What the rule needs of a world, so the rule can be run against a map in a test. */
    public interface Site {
        BlockState state(BlockPos pos);
        void set(BlockPos pos,BlockState state);
        /** Remove the block and drop what it would drop. */
        void breakAndDrop(BlockPos pos,BlockState was);
        /** The fizz (always) and the puff of smoke. */
        void fizz(BlockPos pos);
    }

    /** Apply the rule to the block at {@code pos}. Returns what happened. */
    public static Outcome snuff(Site site,BlockPos pos,boolean tagged,double co2) {
        var state=site.state(pos);
        var outcome=outcome(tagged,state,co2);
        switch(outcome) {
            case UNLIGHT->{site.set(pos,state.setValue(BlockStateProperties.LIT,false));site.fizz(pos);}
            case BREAK->{site.breakAndDrop(pos,state);site.fizz(pos);}
            case NONE->{}
        }
        return outcome;
    }

    /** The CO2 at the middle of a block, from a chunk already in hand. Not the sulfur haze (see the class comment). */
    public static double co2At(VolcanicGas.GasChunk chunk,BlockPos pos) {
        return VolcanicGas.co2(chunk,pos.getX(),pos.getY()+.5,pos.getZ());
    }

    /** The CO2 at the middle of a block of a live level; zero on a level with no planet generator or before it is ready. */
    public static double co2(ServerLevel level,BlockPos pos) {
        if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) return 0;
        try {
            var gas=generator.model().volcanicGas();
            var chunk=gas.chunk(Math.floorDiv(pos.getX(),16),Math.floorDiv(pos.getZ(),16));
            // VO-12: a restless volcano's gas is stronger (the same factor the breath reads).
            return VolcanoUnrest.scaled(level,chunk,co2At(chunk,pos));
        } catch(IllegalStateException notReady) {return 0;}
    }

    /** A block was just placed at {@code pos} (by a player or a dispenser). Returns whether the gas acted. */
    public static boolean placed(ServerLevel level,BlockPos pos,Player placer) {
        var state=level.getBlockState(pos);
        if(!state.is(TAG)) return false;
        double c=co2(level,pos);
        if(c<THRESHOLD) return false;
        boolean drops=placer==null||!placer.isCreative();
        return snuff(new Live(level,drops),pos,true,c)!=Outcome.NONE;
    }

    /** A flint and steel or a fire charge is about to be used on {@code clicked} (a candle or campfire to light) or to set a
     *  fire at {@code fire}. In CO2 the spark does nothing: a fizz and smoke, and the caller cancels the use. */
    public static boolean ignitionBlocked(ServerLevel level,BlockPos clicked,BlockPos fire) {
        if(co2(level,clicked)<THRESHOLD&&co2(level,fire)<THRESHOLD) return false;
        new Live(level,false).fizz(clicked);
        return true;
    }

    private record Live(ServerLevel level,boolean drops) implements Site {
        @Override public BlockState state(BlockPos pos) {return level.getBlockState(pos);}
        @Override public void set(BlockPos pos,BlockState state) {level.setBlock(pos,state,Block.UPDATE_ALL);}
        @Override public void breakAndDrop(BlockPos pos,BlockState was) {
            // A denied removal leaves the placed block in the world. Only refund a removed flame.
            if(level.removeBlock(pos,false)&&drops) Block.dropResources(was,level,pos);
        }
        @Override public void fizz(BlockPos pos) {
            level.playSound(null,pos,SoundEvents.FIRE_EXTINGUISH,SoundSource.BLOCKS,.6f,2.2f+level.getRandom().nextFloat()*.4f);
            level.sendParticles(ParticleTypes.LARGE_SMOKE,pos.getX()+.5,pos.getY()+.6,pos.getZ()+.5,4,.15,.1,.15,.01);
        }
    }
}
