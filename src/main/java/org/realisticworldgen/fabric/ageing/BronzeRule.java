package org.realisticworldgen.fabric.ageing;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.LevelReader;

/** THE BRONZE RULE (MU-2, design MATERIAL-USES.md 1.1): any age may go to brown; brown goes to green only when the block has sky on its top
 *  or a side, or touches water. The rate is vanilla's ({@link AgeRule#VANILLA}); this class decides only whether a block may move on.
 *
 *  <p>{@link #mayMoveOn} is pure, so a test runs it. {@code saltOverride} is the input salt (MU-4) uses to move a sheltered block on: this
 *  card builds no salt right-click, and {@link #TRIGGER}, asked from a random tick, always passes {@code false}. */
public final class BronzeRule {
    private BronzeRule() {}
    /** Stage ordinals of {@link BronzeAge}. */
    public static final int BRIGHT=BronzeAge.BRIGHT.ordinal(),BROWN=BronzeAge.BROWN.ordinal(),GREEN=BronzeAge.GREEN.ordinal();

    /** Sky on the top or a side, or water touching: what turns a brown block green. */
    public static boolean exposed(boolean skyAbove,boolean skyBeside,boolean touchesWater) {return skyAbove||skyBeside||touchesWater;}

    /** Whether a block leaving {@code stage} may move on. Green is the last stage and never moves. Bright goes to brown anywhere, as the
     *  statuary brown of an indoor bronze needs no weather. Brown goes to green only when {@link #exposed}, or when salt overrides the sky rule. */
    public static boolean mayMoveOn(int stage,boolean skyAbove,boolean skyBeside,boolean touchesWater,boolean saltOverride) {
        if(stage>=GREEN) return false;
        if(stage<BROWN) return true;
        return saltOverride||exposed(skyAbove,skyBeside,touchesWater);
    }

    /** The trigger of {@link AgeingMetals#BRONZE}. The scan runs only for brown, after vanilla's gate, so about once per 20 minutes per brown block. */
    public static final AgeTrigger TRIGGER=(level,pos,stage)->{
        if(stage<BROWN) return true;
        return mayMoveOn(stage,skyAbove(level,pos),skyBeside(level,pos),touchesWater(level,pos),false);
    };

    private static boolean skyAbove(LevelReader level,BlockPos pos) {return level.canSeeSky(pos.above());}
    private static boolean skyBeside(LevelReader level,BlockPos pos) {
        for(Direction d:Direction.Plane.HORIZONTAL) if(level.canSeeSky(pos.relative(d))) return true;
        return false;
    }
    private static boolean touchesWater(LevelReader level,BlockPos pos) {
        for(Direction d:Direction.values()) if(level.getFluidState(pos.relative(d)).is(FluidTags.WATER)) return true;
        return false;
    }
}
