package org.realisticworldgen.fabric;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SpeleothemThickness;
import org.realisticworldgen.planet.HallOfGiants;
import org.realisticworldgen.planet.Speleothems;

/** Places the Hall of Giants model's flat calcite chains after generic cave dressing. */
public final class HallOfGiantsBlocks {
    private HallOfGiantsBlocks() {}

    public interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
    }
    public interface Kinds {boolean fullSolid(BlockState state);}
    public interface Skip {boolean at(int x,int y,int z);}
    public static final Skip NO_SKIP=(x,y,z)->false;

    /** The reservation handed to generic {@link CaveDressing}: both planned calcite and retained navigation stay bare. */
    public static boolean reserved(HallOfGiants halls,int x,int y,int z) {
        return halls.claims(x,y,z)||halls.reserved(x,y,z);
    }

    /** Places complete vertical chains whose x/z lies in this chunk. A refused cell rejects its whole chain. */
    public static int place(HallOfGiants halls,int minX,int minZ,int minY,int maxY,Skip later,Store store,Kinds kinds) {
        int laid=0;
        for(var hall:halls.nearChunk(minX,minZ)) for(var column:hall.columns()) {
            if(column.x()<minX||column.x()>=minX+16||column.z()<minZ||column.z()>=minZ+16) continue;
            laid+=placeColumn(column,minY,maxY,later,store,kinds);
        }
        return laid;
    }

    /** Package-visible for the focused adapter test; production columns come only from {@link HallOfGiants}. */
    static int placeColumn(HallOfGiants.Column column,int minY,int maxY,Skip later,Store store,Kinds kinds) {
        int x=column.x(),z=column.z(),lo=column.floorAirY(),hi=column.roofAirY();
        if(lo<minY||hi>maxY||later.at(x,lo-1,z)||later.at(x,hi+1,z)
                ||!kinds.fullSolid(store.get(x,lo-1,z))||!kinds.fullSolid(store.get(x,hi+1,z))) return 0;
        for(int y=lo;y<=hi;y++) if(later.at(x,y,z)||!store.get(x,y,z).isAir()||column.segment(y)==null) return 0;
        for(int y=lo;y<=hi;y++) store.set(x,y,z,state(column.segment(y)));
        return column.height();
    }

    static BlockState state(HallOfGiants.Segment segment) {
        var direction=segment.direction()==HallOfGiants.Direction.UP?Direction.UP:Direction.DOWN;
        var thickness=switch(segment.part()) {
            case BASE->SpeleothemThickness.BASE;
            case MIDDLE->SpeleothemThickness.MIDDLE;
            case TIP_MERGE->SpeleothemThickness.TIP_MERGE;
        };
        return SpeleoContent.speleothem(Speleothems.Family.CALCITE).segment(direction,thickness);
    }
}
