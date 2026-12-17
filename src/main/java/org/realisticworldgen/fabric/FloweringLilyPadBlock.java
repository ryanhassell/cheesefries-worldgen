package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LilyPadBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import org.realisticworldgen.planet.RiverMargins;

/** R474, R225. A FLOWERING LILY PAD: a water lily's flower standing on its pad, white or pink round a boss of gold
 *  stamens. Asked for from play -- "also make a flowering lilypad".
 *
 *  It IS a lily pad. It extends vanilla's own {@link LilyPadBlock}, so every one of the things a player knows a lily
 *  pad by is vanilla's own code and cannot drift from it: it sits on still water and nothing else
 *  ({@code mayPlaceOn}), it is a block and a half thick so a player walks over a pond on it ({@code getShape}), a boat
 *  driven into it breaks it ({@code entityInside}), it is instantly broken, it has no collision to speak of, a piston
 *  pops it, and it drops its own item. Nothing here overrides any of that. What is added is the flower:
 *
 *  <ul>
 *  <li>{@link #PINK} -- white or pink petals. Two flowers of the same species: the white pond lily of cool water and
 *      the rose-coloured one of warm. The generator sets it from the climate ({@link RiverMargins#pink}); a player
 *      planting a bed gets the mix the position gives, so a hand-planted raft is not all one colour.</li>
 *  <li>{@link #OPEN} -- a water lily is open from late spring to the turn of autumn and a closed green bud the rest of
 *      the year, which is R474's "more in summer" as a thing a player can watch happen rather than a number in a
 *      census. It is a random tick: the block asks what time of year it is and opens or shuts, so a pond a player
 *      leaves in flower in summer is in bud when they come back in the winter.</li>
 *  </ul> */
public final class FloweringLilyPadBlock extends LilyPadBlock {
    /** Whether the flower is open, or shut into its bud. */
    public static final BooleanProperty OPEN=BooleanProperty.create("open");
    /** Whether the petals are pink rather than white. */
    public static final BooleanProperty PINK=BooleanProperty.create("pink");

    public FloweringLilyPadBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(OPEN,Boolean.TRUE).setValue(PINK,Boolean.FALSE));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(OPEN,PINK);}

    /** The flower a player plants: open if the year is in flower, and the colour the position gives, so a raft planted
     *  by hand has both colours in it, as a bed the world grew does. */
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        var state=super.getStateForPlacement(context);
        if(state==null) return null;
        var pos=context.getClickedPos();
        return state.setValue(OPEN,open(context.getLevel(),pos))
                .setValue(PINK,(Mth.getSeed(pos.getX(),0,pos.getZ())>>>17&7)<2);
    }

    /** Whether a water lily is in flower at this level's time of year. */
    public static boolean open(net.minecraft.world.level.LevelReader level,BlockPos pos) {
        return !(level instanceof Level real)||RiverMargins.bloomSeason(org.realisticworldgen.fabric.season.Seasons.localPhase(real,pos));
    }

    /** The season, answered a block at a time. A random tick is about once a minute and a half on a given block, so a
     *  pond comes into flower over the first evenings of summer rather than all at once on one tick, and goes over the
     *  same way in the autumn. */
    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        boolean open=RiverMargins.bloomSeason(org.realisticworldgen.fabric.season.Seasons.localPhase(level,pos));
        if(open!=state.getValue(OPEN)&&random.nextInt(3)==0) level.setBlock(pos,state.setValue(OPEN,open),Block.UPDATE_CLIENTS);
    }
}
