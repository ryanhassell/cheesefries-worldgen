package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;

/** R318, R274, R225. THE SCAR: the wall a mound-breaker tore open, and the wall the colony is rebuilding over it.
 *
 *  R318's clause is that the damage LASTS and then heals: "the mounds it has opened stay opened, and the termites
 *  rebuild them over time, so the same field shows fresh damage, old scars and repairs." A block that simply
 *  regenerated after a timer would give the first and last of those and never the middle one, and a field would read
 *  as either whole or broken. So the healing is a walk and not a countdown, and it happens in the world where a player
 *  can come back and see how far it has got.
 *
 *  The rules are {@link TermiteLife#scar}, over any block grid; this block is their adapter to the game.
 *  What a scar does on a random tick, in order:
 *  <ol>
 *  <li>REBUILD OUTWARD. If an air block beside it is inside the hole -- which is decided by counting how much mound is
 *      round that air rather than by asking the planet model, so the block costs six reads and no allocation -- the
 *      termites carry clay into it and it becomes a fresh scar of its own. This is what closes the hole from its back
 *      wall forwards, which is how a real colony seals a breach.</li>
 *  <li>CURE. Otherwise the clay it has already laid hardens one step, and at {@link #CURED} it is wall again -- or, with
 *      mound on all six sides and under two comb within two blocks, nursery (TM-2): the comb an animal ate comes back,
 *      up to a limit.</li>
 *  </ol>
 *  So a field a mound-breaker has worked shows every stage at once: holes opened last night with the comb showing, the
 *  half-filled ones of a week ago, and the dark patches on an otherwise whole mound where one was opened a month back.
 *  A player reading a field can tell where the animal has been and how recently, which is R302's "what it did is left
 *  at block scale" for an animal that works at night and is hard to catch at it.
 *
 *  It is SOFTER than the wall it is rebuilding, because fresh mound clay is not cured -- so breaking into a mound a
 *  second time through an old scar is quicker than cutting fresh wall, which is exactly why a real one goes back to
 *  the same hole. */
public final class TermiteScarBlock extends Block {
    /** How cured the clay is: 0 is what the termites laid last night and {@link #CURED} is wall again. */
    public static final IntegerProperty REPAIR=IntegerProperty.create("repair",0,3);
    public static final int CURED=3;
    /** One random tick in this many does anything at all. At vanilla's rate a scar takes a few in-game days to close
     *  and a few more to cure: long enough that a player can follow an animal by the age of its holes, short enough
     *  that a field does not end up permanently ruined. */
    public static final int WORK_ODDS=5;
    /** How much mound has to be round an air block for it to be INSIDE a hole rather than the sky beside the mound.
     *  Four of six: a block in the open beside a flank touches the wall on one or two sides and no more. */
    public static final int ENCLOSED=4;

    public TermiteScarBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(REPAIR,0));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(REPAIR);}
    @Override protected boolean isRandomlyTicking(BlockState state) {return true;}

    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        var out=TermiteLife.scar(grid(level),pos.getX(),pos.getY(),pos.getZ(),state,random);
        if(out==TermiteLife.Outcome.FILLED)
            MaterialSounds.get(level,BlockSoundSets.PACKED_MUD).placeSound().ifPresent(sound->
                    level.playSound(null,pos,sound,SoundSource.BLOCKS,.35F,1.3F));
    }

    /** A ServerLevel as the rules' block grid. */
    public static TermiteLife.Grid grid(ServerLevel level) {
        var cursor=new BlockPos.MutableBlockPos();
        return new TermiteLife.Grid() {
            @Override public BlockState get(int x,int y,int z) {return level.getBlockState(cursor.set(x,y,z));}
            @Override public void set(int x,int y,int z,BlockState state,int flags) {level.setBlock(cursor.set(x,y,z),state,flags);}
        };
    }

    /** Whether an air block is inside a mound's own cavity rather than in the open air beside it: see
     *  {@link TermiteLife#inside}. */
    static boolean inside(ServerLevel level,BlockPos pos) {
        return TermiteLife.inside(grid(level),pos.getX(),pos.getY(),pos.getZ());
    }
}
