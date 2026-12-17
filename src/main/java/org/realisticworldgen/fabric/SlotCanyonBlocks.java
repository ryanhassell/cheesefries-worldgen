package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.Lithology;
import org.realisticworldgen.planet.SlotCanyons;

/** R383. Turns {@link SlotCanyons.Column}'s codes into block states and lays them into a chunk: the corridor's air, the
 *  rock it keeps round itself, the washed sand and gravel of the floor, the polished band the floods reach, the
 *  chockstones wedged overhead and the plunge pools at the foot of a chamber.
 *
 *  Nothing decides anything here. Every choice is the rule's ({@link SlotCanyons.Column#carve} and
 *  {@link SlotCanyons.Column#dress}), so the report draws exactly what the game builds. */
public final class SlotCanyonBlocks {
    private SlotCanyonBlocks() {}

    /** Where the wall's own rock comes from: the region's stratigraphy at a block, as the tiankeng's walls take it. */
    public interface Rock {BlockState at(int x,int y,int z);}
    /** The rock's UNIT at a block, so the polish can pick the smooth face of the sandstone that is actually there. */
    public interface Unit {Lithology.Unit at(int x,int y,int z);}
    public interface Store {BlockState get(int x,int y,int z);void set(int x,int y,int z,BlockState state);}
    /** The column's own ground, for the carve's upper bound: the chunk's heightmap. */
    public interface Ground {int height(int x,int z);}

    /** The carve, run after the cave rivers and before the heightmaps are primed: the corridor's air, the rock under its
     *  floor, the rock kept round the whole of it wherever the fill left fluid or a void, and the chockstones. */
    public static void carve(SlotCanyons canyons,int minX,int minZ,int minY,int maxY,Rock rock,Store store) {
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            var column=canyons.column(bx,bz);
            if(column==null) continue;
            for(int y=Math.max(minY,column.minY),hi=Math.min(maxY,column.maxY);y<=hi;y++) {
                var code=column.carve(y);
                if(code==SlotCanyons.Block.KEEP) continue;
                var old=store.get(bx,y,bz);
                switch(code) {
                    case AIR -> {if(!old.isAir()) store.set(bx,y,bz,Blocks.AIR.defaultBlockState());}
                    // Rock only where the fill left air, fluid or loose ground, so the cut never repaints the bench it
                    // is cut into; a chockstone is a boulder, so it goes in whatever is there.
                    case FLOOR,SEAL -> {if(old.isAir()||!old.getFluidState().isEmpty()) store.set(bx,y,bz,rock.at(bx,y,bz));}
                    case CHOCK -> store.set(bx,y,bz,rock.at(bx,y,bz));
                    default -> {}
                }
            }
        }
    }

    /** The dressing, run after the surface pass: the washed sand over the gravel of the floor, the POLISH on the wall
     *  the floods reach, and the plunge pool at the foot of a chamber.
     *
     *  The polish is vanilla's smooth sandstone of whichever sandstone the wall is (R225: nothing new is needed for a
     *  wall that has been sanded by its own floods). Above the flood's reach the wall keeps the bedded rock the surface
     *  pass painted, so the band a player sees is the band the water actually reaches. */
    public static void dress(SlotCanyons canyons,int minX,int minZ,int minY,int maxY,Unit unit,Store store) {
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            var column=canyons.column(bx,bz);
            if(column==null) continue;
            for(int y=Math.max(minY,column.minY),hi=Math.min(maxY,column.maxY);y<=hi;y++) {
                var code=column.dress(y);
                if(code==SlotCanyons.Block.KEEP) continue;
                var old=store.get(bx,y,bz);
                BlockState state=switch(code) {
                    case SAND -> sand(unit.at(bx,y,bz));
                    case GRAVEL -> Blocks.GRAVEL.defaultBlockState();
                    case POLISHED -> polish(unit.at(bx,y,bz));
                    case POOL -> Blocks.WATER.defaultBlockState();
                    default -> null;
                };
                if(state==null) continue;
                // The pool only ever stands in air; everything else replaces ground and never fills a void.
                if(code==SlotCanyons.Block.POOL) {if(!old.isAir()) continue;}
                else if(old.isAir()||!old.getFluidState().isEmpty()) continue;
                if(state!=old) store.set(bx,y,bz,state);
            }
        }
    }

    /** The smooth face of the wall's own sandstone; anything else the bench happens to hold keeps its own block. */
    private static BlockState polish(Lithology.Unit unit) {
        return switch(unit) {
            case RED_SANDSTONE -> Blocks.SMOOTH_RED_SANDSTONE.defaultBlockState();
            case SANDSTONE -> Blocks.SMOOTH_SANDSTONE.defaultBlockState();
            default -> null;
        };
    }
    /** The sand on the floor: the grain of the rock the flood cut it out of. */
    private static BlockState sand(Lithology.Unit unit) {
        return unit==Lithology.Unit.RED_SANDSTONE?Blocks.RED_SAND.defaultBlockState():Blocks.SAND.defaultBlockState();
    }
}
