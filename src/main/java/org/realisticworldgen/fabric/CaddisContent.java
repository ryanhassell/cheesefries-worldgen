package org.realisticworldgen.fabric;

import java.util.Locale;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Bed names are serialized in old saves. Remaining stacks still take the local bed appearance. */
final class CaddisContent {
    private CaddisContent() {}

    /** The three host beds, one block tile each. */
    enum Bed implements StringRepresentable {
        SAND,GRAVEL,BLACK_SAND;
        @Override public String getSerializedName() {return name().toLowerCase(Locale.ROOT);}
    }

    /** The look a bed block gives a case: plain sand, plain gravel (vanilla's or the mod's) or the mod's black sand; null for any other
     *  block, a gilded bed included (a case on gilded ground would mark it). */
    static Bed bedOf(BlockState s) {
        if(s.is(Blocks.SAND)) return Bed.SAND;
        if(s.is(WorldgenContent.BLACK_SAND)) return Bed.BLACK_SAND;
        if(s.is(Blocks.GRAVEL)||s.is(RockContent.GRAVELS_TAG)) return Bed.GRAVEL;
        return null;
    }
}
