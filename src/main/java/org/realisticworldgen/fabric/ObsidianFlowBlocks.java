package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.ObsidianFlows;
import org.realisticworldgen.planet.RockFamily;

/** R220. The blocks of an obsidian flow: {@link ObsidianFlows.Column}'s codes translated into block states over any block
 *  store, so the generator lays a chunk's flows and a test lays them in memory by the same code.
 *
 *  Vanilla obsidian is the dense glass of the flow's body and of the spines, because that is exactly what it is (R225), and
 *  the mod's own breccia is the welded block-and-ash rubble the front shed. The two new blocks are the ones nothing vanilla
 *  carries: {@code realistic_worldgen:banded_obsidian}, the glass streaked by the bands the lava was folded into, and
 *  {@code realistic_worldgen:pumice}, the frothy grey glass of the carapace and the troughs.
 *
 *  Laid after the surface pass, so the soil and sediment the pass laid round the flow are the ones the build meets, and the
 *  flow buries the ones under it rather than being buried by them; before the carvers, which are masked over every column it
 *  builds, and before the features, which then see the flow's own top as the ground. */
final class ObsidianFlowBlocks {
    private ObsidianFlowBlocks() {}
    /** Where the blocks are read and written. */
    interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
    }
    static final BlockState OBSIDIAN=Blocks.OBSIDIAN.defaultBlockState();

    /** The block state a flow code is laid as. */
    static BlockState state(ObsidianFlows.Block code) {
        return switch(code) {
            case OBSIDIAN -> OBSIDIAN;
            case BANDED -> WorldgenContent.BANDED_OBSIDIAN.defaultBlockState();
            case PUMICE -> WorldgenContent.PUMICE.defaultBlockState();
            case BRECCIA -> RockContent.rock(RockFamily.BRECCIA).defaultBlockState();
            case KEEP -> null;
        };
    }

    /** Builds the flow in the sixteen columns at (minX, minZ). {@code ground} is each column's top solid block after the
     *  surface pass; the flow is laid from there (or from the model's own ground, whichever is lower, so no seam of soil is
     *  left under a lobe) up to its top. A column standing in water, or holding a block entity anywhere the flow would
     *  reach, is left alone: the rule already keeps a flow off every channel, lake and shore, and this is the block-level
     *  guard for water the model does not know about. Returns blocks written. */
    static long build(ObsidianFlows flows,long planet,int minX,int minZ,int minY,int maxY,java.util.function.IntBinaryOperator ground,Store store) {
        if(!flows.touches(minX,minZ)) return 0;
        long written=0;
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            var column=flows.column(bx,bz);
            if(column==null) continue;
            int surface=ground.applyAsInt(bx,bz);
            if(surface<=minY+4||column.top>=maxY-2) continue;
            // Water over the column the model did not place: leave it, rather than damming it with glass.
            if(!store.get(bx,surface+1,bz).getFluidState().isEmpty()) continue;
            int base=Math.max(minY+1,Math.min(surface,column.ground));
            boolean clear=true;
            for(int y=base;y<=column.top&&clear;y++) if(store.get(bx,y,bz).hasBlockEntity()) clear=false;
            if(!clear) continue;
            for(int y=base;y<=column.top;y++) {
                var code=column.at(y,base,planet);
                if(code==ObsidianFlows.Block.KEEP) continue;
                var laid=state(code);
                var old=store.get(bx,y,bz);
                if(laid==null||laid==old) continue;
                // Over the ground the flow fills only what it can push into: air, a plant, or the snow the surface rule laid.
                if(y>surface&&!old.isAir()&&!(old.canBeReplaced()&&old.getFluidState().isEmpty())) continue;
                store.set(bx,y,bz,laid);written++;
            }
            // Nothing grows on a flow: whatever the surface rule left standing on the ground the lava buried goes with it.
            var over=store.get(bx,column.top+1,bz);
            if(!over.isAir()&&over.canBeReplaced()&&over.getFluidState().isEmpty()) {store.set(bx,column.top+1,bz,Blocks.AIR.defaultBlockState());written++;}
        }
        return written;
    }
}
