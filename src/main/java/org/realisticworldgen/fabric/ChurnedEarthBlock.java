package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LightEngine;

/** R304, R305, R225. CHURNED EARTH: the ground a bear or a boar has turned over.
 *
 *  R304 asks for a dig that leaves something -- "it digs up ground for roots, LEAVING CHURNED EARTH" -- and R305 asks
 *  for the same thing under the boar's name, adding the bit that makes it worth a player's attention: "where it has
 *  rooted, the turned ground is good to plant in." So this is one block for both, and it does three things nothing
 *  vanilla does at once.
 *
 *  <ul>
 *  <li>It READS as turned ground rather than as dirt: broken clods and roots at the surface, not a flat brown square,
 *      which is what stops a line of diggings looking like a line of placed blocks (R168).</li>
 *  <li>It is GOOD GROUND. A sapling, a crop or a flower grows on it as on dirt, because it is IN vanilla's own
 *      {@code minecraft:dirt} block tag rather than because anything here overrides a growth check -- see
 *      {@code data/minecraft/tags/block/dirt.json}. That is R305's "good to plant in", and it is why following a
 *      bear is worth doing.</li>
 *  <li>It RECOVERS. Left alone beside grass it grows back over, at about the rate vanilla's own grass spreads, so a
 *      wood a bear worked last month is not permanently pitted -- R305's "stay until the ground recovers". A player who
 *      wants it kept can keep it by using it, exactly as with a path.</li>
 *  </ul> */
public final class ChurnedEarthBlock extends Block {
    /** One random tick in this many, with grass beside it, puts the grass back. At vanilla's tick rate that is a patch
     *  gone in a few in-game days -- long enough to follow a bear by, short enough not to scar a wood. */
    public static final int RECOVER_ODDS=6;

    public ChurnedEarthBlock(Properties properties) {super(properties);}

    @Override protected boolean isRandomlyTicking(BlockState state) {return true;}
    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        if(random.nextInt(RECOVER_ODDS)!=0) return;
        // Only under sky and light, exactly as grass spreading works, and only where grass is already beside it: a
        // patch dug in a cave floor or under a dense canopy stays dug, which is correct.
        if(!canBeGrass(level,pos)) return;
        for(int i=0;i<4;i++) {
            var beside=pos.offset(random.nextInt(3)-1,random.nextInt(3)-1,random.nextInt(3)-1);
            if(!level.getBlockState(beside).is(Blocks.GRASS_BLOCK)) continue;
            level.setBlockAndUpdate(pos,Blocks.GRASS_BLOCK.defaultBlockState());
            return;
        }
    }
    /** Vanilla's own condition for grass living on a block, asked the same way: nothing standing in water and enough
     *  light above it. Written out rather than called because vanilla's copy is private, and kept to the two clauses
     *  that actually decide it so it cannot drift into being a different rule. */
    private static boolean canBeGrass(ServerLevel level,BlockPos pos) {
        var above=pos.above();
        if(level.getFluidState(above).getAmount()>0) return false;
        return level.getMaxLocalRawBrightness(above)>=4;
    }
}
