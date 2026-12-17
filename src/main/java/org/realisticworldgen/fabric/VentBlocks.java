package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import org.realisticworldgen.planet.HydrothermalVents;

/** R216. The blocks of a hydrothermal vent field, laid after the surface pass: a translation of
 *  {@link HydrothermalVents#column}'s rocks into block states over any block store, so the generator builds them in a chunk
 *  and a test builds them in memory by the same code. Every block is decided from the field's own lists, so a chimney cut by
 *  a chunk border is built to the same plan from both sides. */
final class VentBlocks {
    private VentBlocks() {}
    interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
    }
    static BlockState state(HydrothermalVents.Rock rock) {
        return switch(rock) {
            case SULFIDE -> WorldgenContent.SULFIDE.defaultBlockState();
            case VENT -> WorldgenContent.SULFIDE_VENT.defaultBlockState();
            case BLACKSTONE -> Blocks.BLACKSTONE.defaultBlockState();
            case BASALT -> Blocks.BASALT.defaultBlockState();
            case TUFF -> Blocks.TUFF.defaultBlockState();
            case GYPSUM -> WorldgenContent.GYPSUM.defaultBlockState();
            case WORMS -> WorldgenContent.TUBE_WORMS.defaultBlockState();
        };
    }

    /** Builds the vent fields in the sixteen columns at (minX, minZ). {@code ground} is each column's top solid block after the
     *  surface pass. A column is built only where sea water stands over that ground; its ground block is repainted only where
     *  it is plain solid ground (no fluid, no block entity), and everything over it is laid only into still water, so a
     *  chimney never cuts into a slope it passes and nothing is laid in air. Tube worms stand only on a solid block. */
    static void build(HydrothermalVents vents,int minX,int minZ,int minY,int maxY,java.util.function.IntBinaryOperator ground,Store store) {
        var fields=vents.near(minX,minZ,minX+15,minZ+15);
        if(fields.isEmpty()) return;
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            int g=ground.applyAsInt(bx,bz);
            if(g<=minY+4) continue;
            var rocks=HydrothermalVents.column(fields,bx,bz,g);
            if(rocks==null||g+rocks.length>=maxY-2) continue;
            if(!water(store.get(bx,g+1,bz))) continue;
            var floor=store.get(bx,g,bz);
            boolean solidGround=floor.getFluidState().isEmpty()&&!floor.hasBlockEntity()&&floor.isSolidRender();
            if(rocks[0]!=null&&rocks[0]!=HydrothermalVents.Rock.WORMS&&solidGround) store.set(bx,g,bz,state(rocks[0]));
            for(int k=1;k<rocks.length;k++) {
                var rock=rocks[k];
                if(rock==null) continue;
                if(!water(store.get(bx,g+k,bz))) continue;
                if(rock==HydrothermalVents.Rock.WORMS) {
                    var under=store.get(bx,g+k-1,bz);
                    if(!under.isSolidRender()) continue;
                }
                store.set(bx,g+k,bz,state(rock));
            }
        }
    }
    static boolean water(BlockState state) {return state.is(Blocks.WATER)&&state.getFluidState().isSourceOfType(Fluids.WATER);}
}
