package org.realisticworldgen.fabric;

import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.IceShelves;

/** R395. The blocks of an ice shelf, laid after the surface pass and after the glaciers: a translation of
 *  {@link IceShelves}' answers into block states over any block store, so the generator builds a shelf in a chunk and a
 *  test builds one in memory by the same code.
 *
 *  Per column, whatever the rule says that column is. The PLAIN is filled from its keel -- or the sea bed, where the bed
 *  is shallower -- to its surface: firn at the top, packed ice under it and the old blue ice deep down, so the calving
 *  front shows the three in their order. A TIDAL CRACK is the sea's own water up to the sea's own level and air over it,
 *  walled by the ice either side. A LAKE is its water, laid level a block under the lowest ice round it, on a bed of blue
 *  ice. The APRON is ice on the coast's own ground, and a BERG is ice from the sea bed it grounded on to its top.
 *
 *  Only what the shelf may displace is replaced: air, water, snow, loose cover the surface pass left, and ice -- the
 *  fast ice, a glacier's calved raft, the thin snout of a tidewater tongue the shelf engulfs. The country's rock, a
 *  glacier's rubble and anything else solid stays where it stands, and the shelf meets it. */
final class IceShelfBlocks {
    private IceShelfBlocks() {}
    interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
    }

    /** {@code ground} gives the top solid block of a column (the surface heightmap's, which does not count water). */
    static void build(IceShelves shelves,int minX,int minZ,int minY,int maxY,java.util.function.IntBinaryOperator ground,Store store) {
        if(!shelves.touches(minX,minZ)) return;
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            var a=shelves.at(bx,bz);
            if(a==null) {
                // The sea against the cliff and round a berg is held too: its bed settled, so no sand lid over a pocket
                // of water is left for the freezing at the ice's edge to drop through.
                if(shelves.skirts(bx,bz)) {
                    int g=ground.applyAsInt(bx,bz);
                    if(g>minY+12) settle(store,bx,g,bz,minY);
                }
                continue;
            }
            var layout=shelves.layout(a.shelf());
            int g=ground.applyAsInt(bx,bz);
            if(g<=minY+4) continue;
            settle(store,bx,g,bz,minY);
            int top=a.top();
            if(top>=maxY-2) continue;
            // Loose cover over the ground the ice now buries: snow layers, grass, a plant the pass left.
            for(int y=g+1;y<=Math.min(maxY-2,top+1);y++) {
                var old=store.get(bx,y,bz);
                if(!old.isAir()&&old.getFluidState().isEmpty()&&old.canBeReplaced()) store.set(bx,y,bz,Blocks.AIR.defaultBlockState());
            }
            for(int y=Math.max(minY+2,(int)Math.floor(Math.min(g,a.keel()))-1);y<=top;y++) {
                var code=layout.code(a,bx,y,bz,g);
                if(code==IceShelves.Material.NONE) continue;
                var old=store.get(bx,y,bz);
                if(!displaceable(old)) continue;
                var state=state(code);
                if(state!=old) store.set(bx,y,bz,state);
            }
        }
    }
    /** How far under a column's top solid block a loose bed is looked at, and the deepest pocket filled. */
    static final int SETTLE_DEPTH=10,POCKET_DEPTH=12;
    /** Settles a column's bed: wherever sand or gravel lies over water or air within {@link #SETTLE_DEPTH} of its top,
     *  the pocket under it is filled with the same sediment down to the ground that holds it -- what the sea would have
     *  washed into it. The surface pass leaves such lids over flooded voids in shallow water; they stand until something
     *  beside them updates, and then drop and let the water above them run. At a shelf's edge the thing that updates is
     *  vanilla freezing the sea surface in the shelf's cold biome, which is what the world smoke caught at MEDIUM's
     *  nearest shelf: thirty-three blocks of running water that the same square without the shelf does not have. */
    static void settle(Store store,int x,int top,int z,int minY) {
        for(int y=top;y>top-SETTLE_DEPTH&&y>minY+POCKET_DEPTH+2;y--) {
            var state=store.get(x,y,z);
            if(!(state.getBlock() instanceof net.minecraft.world.level.block.FallingBlock)) continue;
            var under=store.get(x,y-1,z);
            if(!under.isAir()&&under.getFluidState().isEmpty()) continue;
            // Only a pocket with a floor: a void running deeper than that is a cave's, and filling part of it would
            // only move the lid down.
            int floor=-1;
            for(int d=1;d<=POCKET_DEPTH+1;d++) {
                var below=store.get(x,y-d,z);
                if(!below.isAir()&&below.getFluidState().isEmpty()) {floor=d;break;}
            }
            if(floor<0) continue;
            for(int d=1;d<floor;d++) store.set(x,y-d,z,state);
        }
    }
    /** What the ice may stand in: air, water, snow, loose cover, and ice -- the shelf's own, the fast ice, a raft of a
     *  glacier's. Never the country's rock or a glacier's body, which the shelf meets rather than replaces. */
    static boolean displaceable(BlockState old) {
        if(old.isAir()||!old.getFluidState().isEmpty()) return true;
        if(old.is(Blocks.SNOW)||old.is(Blocks.SNOW_BLOCK)||old.is(Blocks.POWDER_SNOW)||old.is(Blocks.ICE)) return true;
        if(old.is(BlockTags.ICE)) return true;
        return old.canBeReplaced();
    }
    static BlockState state(IceShelves.Material code) {
        return switch(code) {
            case FIRN->Blocks.SNOW_BLOCK.defaultBlockState();
            case PACKED_ICE->Blocks.PACKED_ICE.defaultBlockState();
            case BLUE_ICE->Blocks.BLUE_ICE.defaultBlockState();
            case WATER->Blocks.WATER.defaultBlockState();
            case AIR,NONE->Blocks.AIR.defaultBlockState();
        };
    }
}
