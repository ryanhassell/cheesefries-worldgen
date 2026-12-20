package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.RiverCaveDeltas;
import org.realisticworldgen.planet.Sediment;

/** Supported sediment bars laid after the parent lake and restored after later decoration. */
public final class RiverCaveDeltaBlocks {
    private RiverCaveDeltaBlocks() {}
    public interface Store {BlockState get(int x,int y,int z);void set(int x,int y,int z,BlockState state);}
    public interface Skip {boolean at(int x,int y,int z);}

    /** Each column is emitted bottom-up onto its modeled solid lake floor; no sediment is suspended over water. */
    public static void place(RiverCaveDeltas deltas,int minX,int minZ,int minY,int maxY,Skip later,Store store) {
        deltas.forEachDeposit(minX,minZ,writer(minY,maxY,later,store));
    }

    static RiverCaveDeltas.Deposit writer(int minY,int maxY,Skip later,Store store) {
        class Support {int x=Integer.MIN_VALUE,z;boolean broken;}
        var support=new Support();
        return (x,y,z,grain)->{
            if(support.x!=x||support.z!=z){support.x=x;support.z=z;support.broken=false;}
            if(y<minY||y>maxY){support.broken=true;return;}
            var old=store.get(x,y,z);
            // Preserve containers and keep the space above a non-solid lid clear of sediment.
            if(later.at(x,y,z)||RiverCaveFeatureBlocks.protectedCell(old)) {
                support.broken=!fullSolid(old);
                return;
            }
            var state=material(grain);
            // An earlier placement may still have sediment above a later cave's new hole. Retain a broken-column
            // marker so these old blocks cannot falsely count as support for each other. Only our own sediment is
            // removed; the later cave's voxels remain authoritative. A later solid floor can support a new column.
            var below=store.get(x,y-1,z);
            if(support.broken||!fullSolid(below)) {
                support.broken=true;
                if(state.equals(old))store.set(x,y,z,Blocks.AIR.defaultBlockState());
                return;
            }
            if(!state.equals(old))store.set(x,y,z,state);
        };
    }
    private static boolean fullSolid(BlockState state) {
        return state.getFluidState().isEmpty()&&state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE,BlockPos.ZERO);
    }

    static BlockState material(Sediment grain) {
        return switch(grain) {
            case GRAVEL->Blocks.GRAVEL.defaultBlockState();
            case SAND->Blocks.SAND.defaultBlockState();
            case CLAY->Blocks.CLAY.defaultBlockState();
            // Mud has a lowered collision top; packed mud keeps the model's full solid bar/head boundary.
            case SILT,ORGANIC,ABYSSAL->Blocks.PACKED_MUD.defaultBlockState();
            case VOLCANIC->Blocks.TUFF.defaultBlockState();
            case CARBONATE->Blocks.CALCITE.defaultBlockState();
            case EVAPORITE->Blocks.CLAY.defaultBlockState();
        };
    }
}
