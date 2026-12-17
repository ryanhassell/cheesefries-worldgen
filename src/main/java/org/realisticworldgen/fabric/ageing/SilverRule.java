package org.realisticworldgen.fabric.ageing;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** THE SILVER RULE (MU-3, design MATERIAL-USES.md 1.1): silver tarnishes only within Manhattan {@link #RANGE} of vanilla sulfur
 *  ({@code SULFUR} or {@code POTENT_SULFUR}), because silver tarnish is silver sulphide. Anywhere else it stays bright for ever.
 *  Inside the range it moves on at the flat rate ({@link AgeRule#FLAT}, set on {@link AgeingMetals#SILVER}): the flat rule reads no
 *  neighbours, so a bright block outside the range freezes none of the blocks inside it, which vanilla's rule would do within 4.
 *  Salt does nothing to silver.
 *
 *  <p>{@link #near} and {@link #mayMoveOn} are pure, so a test runs them; {@link #TRIGGER} is the one scan, run from {@code getNextState}
 *  after vanilla's 20-minute gate, so about once per 20 minutes per block, over at most {@link #CELLS} cells. */
public final class SilverRule {
    private SilverRule() {}
    /** Manhattan range of sulfur that tarnishes silver. */
    public static final int RANGE=6;
    /** The cells within {@link #RANGE} of a block, itself included: the 3D Manhattan ball of radius 6. */
    public static final int CELLS=377;

    /** Whether a cell at this offset from the silver block is inside the range. */
    public static boolean near(int dx,int dy,int dz) {return Math.abs(dx)+Math.abs(dy)+Math.abs(dz)<=RANGE;}

    /** Whether a block leaving a stage may move on: only with sulfur in range. The last stage never moves (the rule, not this, stops it). */
    public static boolean mayMoveOn(boolean sulfurInRange) {return sulfurInRange;}

    public static boolean isSulfur(BlockState state) {return state.is(Blocks.SULFUR)||state.is(Blocks.POTENT_SULFUR);}

    /** Sulfur anywhere in range of {@code pos}. Cells in an unloaded chunk are skipped, so the scan never loads one. */
    public static boolean sulfurInRange(LevelReader level,BlockPos pos) {
        var p=new BlockPos.MutableBlockPos();
        for(int dy=-RANGE;dy<=RANGE;dy++) for(int dx=-(RANGE-Math.abs(dy));dx<=RANGE-Math.abs(dy);dx++) {
            int rest=RANGE-Math.abs(dy)-Math.abs(dx);
            for(int dz=-rest;dz<=rest;dz++) {
                p.set(pos.getX()+dx,pos.getY()+dy,pos.getZ()+dz);
                if(level.hasChunkAt(p)&&isSulfur(level.getBlockState(p))) return true;
            }
        }
        return false;
    }

    /** The trigger of {@link AgeingMetals#SILVER}: the same question at every stage. */
    public static final AgeTrigger TRIGGER=(level,pos,stage)->mayMoveOn(sulfurInRange(level,pos));
}
