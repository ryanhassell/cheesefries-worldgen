package org.realisticworldgen.fabric;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HangingMossBlock;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SpeleothemThickness;
import org.realisticworldgen.planet.AnchialineCaves;

/** R275. Turns {@link AnchialineCaves.Column}'s codes into block states and lays them into a chunk: the cave's air, its
 *  fresh water, the halocline and the salt water under it, the rock it leaves round itself, the silt and breakdown of its
 *  floor, the bedded limestone of its walls, the drowned dripstone on its roofs, the roots that hang to the water and what
 *  grows where a cenote lets the daylight in.
 *
 *  Nothing decides anything here. Every choice is the rule's ({@link AnchialineCaves.Column#carve} and
 *  {@link AnchialineCaves.Column#dress}), so the report draws exactly what the game builds. */
public final class AnchialineBlocks {
    private AnchialineBlocks() {}

    /** Where the wall's own rock comes from: the region's stratigraphy at a block, as the cave river's walls take it. */
    public interface Rock {BlockState at(int x,int y,int z);}
    /** The column's own ground, for the carve's upper bound. */
    public interface Ground {int height(int x,int z);}
    public interface Store {BlockState get(int x,int y,int z);void set(int x,int y,int z,BlockState state);}

    /** The carve, run after the cave rivers and before the heightmaps are primed: the cave's water and the air over it,
     *  rock where its floor has to be solid, and rock round the whole of it wherever the fill left a void or an aquifer's
     *  fluid, so nothing can drain the cave and nothing can pour into it. A chunk no system reaches costs one lookup per
     *  corner. */
    public static void carve(AnchialineCaves caves,int minX,int minZ,int minY,int maxY,Ground ground,Rock rock,Store store) {
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            var column=caves.column(bx,bz);
            if(column==null) continue;
            int top=ground.height(bx,bz);
            for(int y=Math.max(minY,column.minY),hi=Math.min(maxY,column.maxY);y<=hi;y++) {
                var code=column.carve(y,top);
                if(code==AnchialineCaves.Block.KEEP) continue;
                var old=store.get(bx,y,bz);
                switch(code) {
                    case AIR -> {if(!old.isAir()) store.set(bx,y,bz,Blocks.AIR.defaultBlockState());}
                    case FRESH -> store.set(bx,y,bz,Blocks.WATER.defaultBlockState());
                    case HALOCLINE -> store.set(bx,y,bz,AnchialineContent.HALOCLINE.defaultBlockState());
                    case SALT -> store.set(bx,y,bz,AnchialineContent.SALT_WATER.defaultBlockState());
                    // Rock only where the fill left air, fluid or loose ground: a block of the country's own rock is left
                    // exactly where it stands, so a system never repaints the coast it runs under.
                    case RUBBLE,SEAL -> {if(old.isAir()||!old.getFluidState().isEmpty()) store.set(bx,y,bz,rock.at(bx,y,bz));}
                    default -> {}
                }
            }
        }
    }

    /** The dressing, run after the surface pass: the wall's bedded rock, the floor's silt, flowstone, chips and breakdown,
     *  the drowned dripstone hanging in the fresh water, the roots hanging to it out of the air, and the vines, moss and
     *  glow lichen round a cenote's shaft. */
    public static void dress(AnchialineCaves caves,int minX,int minZ,int minY,int maxY,Ground ground,Rock rock,Store store) {
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            var column=caves.column(bx,bz);
            if(column==null) continue;
            int top=ground.height(bx,bz);
            for(int y=Math.max(minY,column.minY),hi=Math.min(maxY,column.maxY);y<=hi;y++) {
                var code=column.dress(y,top);
                if(code==AnchialineCaves.Block.KEEP) continue;
                var old=store.get(bx,y,bz);
                BlockState state=switch(code) {
                    case WALL,BREAKDOWN -> rock.at(bx,y,bz);
                    case SILT -> Blocks.CLAY.defaultBlockState();
                    case FLOWSTONE -> Blocks.CALCITE.defaultBlockState();
                    case GRAVEL -> Blocks.GRAVEL.defaultBlockState();
                    case MUD -> Blocks.MUD.defaultBlockState();
                    case SOIL -> Blocks.COARSE_DIRT.defaultBlockState();
                    case GRASS -> Blocks.GRASS_BLOCK.defaultBlockState();
                    case MOSS -> Blocks.MOSS_BLOCK.defaultBlockState();
                    case MOSS_CARPET -> Blocks.MOSS_CARPET.defaultBlockState();
                    case CALCITE_DOWN_BASE -> dripstone(SpeleothemThickness.BASE);
                    case CALCITE_DOWN_MIDDLE -> dripstone(SpeleothemThickness.MIDDLE);
                    case CALCITE_DOWN_TIP -> dripstone(SpeleothemThickness.TIP);
                    case CALCITE_UP_BASE -> upstone(SpeleothemThickness.BASE);
                    case CALCITE_UP_TIP -> upstone(SpeleothemThickness.TIP);
                    case ROOT -> AnchialineContent.CAVE_ROOTS.defaultBlockState().setValue(HangingMossBlock.TIP,false);
                    case ROOT_TIP -> AnchialineContent.CAVE_ROOTS.defaultBlockState().setValue(HangingMossBlock.TIP,true);
                    case VINE -> null;
                    case GLOW_LICHEN -> null;
                    default -> null;
                };
                // The two that have to look at the rock they cling to: a vine takes every side that has one, a patch of
                // glow lichen takes one side.
                if(state==null) {
                    int sides=caves.rockSides(column,y);
                    switch(code) {
                        case VINE -> state=vine(sides);
                        case GLOW_LICHEN -> state=lichen(sides);
                        default -> {}
                    }
                    if(state==null) continue;
                }
                // Where each thing may stand: rock and floor cover over whatever solid or fluid is there and never into the
                // cave's air; a drowned stalactite only in water, which it is waterlogged into; everything that grows only
                // in the cave's air.
                boolean allowed=switch(code) {
                    case WALL,BREAKDOWN,SILT,FLOWSTONE,GRAVEL,MUD,SOIL,GRASS,MOSS,RUBBLE -> !old.isAir();
                    case CALCITE_DOWN_BASE,CALCITE_DOWN_MIDDLE,CALCITE_DOWN_TIP,CALCITE_UP_BASE,CALCITE_UP_TIP ->
                            !old.getFluidState().isEmpty();
                    default -> old.isAir();
                };
                if(!allowed) continue;
                if(state!=old) store.set(bx,y,bz,state);
            }
        }
    }

    /** A drowned stalactite: calcite, hanging (these caves are limestone; vanilla's pointed dripstone is the dripstone cave biome's). */
    private static BlockState dripstone(SpeleothemThickness thickness) {
        return SpeleoContent.speleothem(org.realisticworldgen.planet.Speleothems.Family.CALCITE).defaultBlockState()
                .setValue(BlockStateProperties.VERTICAL_DIRECTION,Direction.DOWN)
                .setValue(BlockStateProperties.SPELEOTHEM_THICKNESS,thickness)
                .setValue(BlockStateProperties.WATERLOGGED,true);
    }
    private static BlockState upstone(SpeleothemThickness thickness) {
        return SpeleoContent.speleothem(org.realisticworldgen.planet.Speleothems.Family.CALCITE).defaultBlockState()
                .setValue(BlockStateProperties.VERTICAL_DIRECTION,Direction.UP)
                .setValue(BlockStateProperties.SPELEOTHEM_THICKNESS,thickness)
                .setValue(BlockStateProperties.WATERLOGGED,true);
    }
    /** North, south, east and west, in the order {@link AnchialineCaves#rockSides} reports them. */
    private static final Direction[] SIDES={Direction.NORTH,Direction.SOUTH,Direction.EAST,Direction.WEST};
    private static BlockState vine(int sides) {
        BlockState state=Blocks.VINE.defaultBlockState();boolean any=false;
        for(int k=0;k<SIDES.length;k++) {
            if((sides&1<<k)==0) continue;
            state=state.setValue(VineBlock.getPropertyForFace(SIDES[k]),true);any=true;
        }
        return any?state:null;
    }
    private static BlockState lichen(int sides) {
        for(int k=0;k<SIDES.length;k++) if((sides&1<<k)!=0)
            return Blocks.GLOW_LICHEN.defaultBlockState().setValue(MultifaceBlock.getFaceProperty(SIDES[k]),true);
        return null;
    }
}
