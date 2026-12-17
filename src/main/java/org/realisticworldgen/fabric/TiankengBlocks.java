package org.realisticworldgen.fabric;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.HangingMossBlock;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import org.realisticworldgen.planet.Tiankengs;

/** R268. Turns {@link Tiankengs.Column}'s codes into block states and lays them into a chunk: the pit's air, the rock it
 *  leaves round itself, the breakdown floor and its cover, the bedded limestone of the wall, the hanging garden on it, and
 *  the fall off the rim.
 *
 *  Nothing decides anything here. Every choice is the rule's ({@link Tiankengs.Column#carve} and
 *  {@link Tiankengs.Column#dress}), so the report draws exactly what the game builds. */
public final class TiankengBlocks {
    private TiankengBlocks() {}

    /** Where the wall's own rock comes from: the region's stratigraphy at a block, as the cave river's walls take it. */
    public interface Rock {BlockState at(int x,int y,int z);}
    public interface Store {BlockState get(int x,int y,int z);void set(int x,int y,int z,BlockState state);void flow(int x,int y,int z);}

    /** The carve, run after the cave rivers and before the heightmaps are primed: the pit's air, rock where its floor has to
     *  be solid, and rock round the whole of it wherever the fill left fluid or a void. A chunk no pit reaches costs one
     *  lookup per corner. */
    public static void carve(Tiankengs pits,int minX,int minZ,int minY,int maxY,Ground ground,Rock rock,Store store) {
        var filled=new java.util.ArrayList<Integer>();
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            var column=pits.column(bx,bz);
            if(column==null) continue;
            int top=ground.height(bx,bz);
            filled.clear();
            for(int y=Math.max(minY,column.minY),hi=Math.min(maxY,column.maxY);y<=hi;y++) {
                var code=column.carve(y,top);
                if(code==Tiankengs.Block.KEEP) continue;
                var old=store.get(bx,y,bz);
                switch(code) {
                    case AIR -> {if(!old.isAir()) store.set(bx,y,bz,Blocks.AIR.defaultBlockState());}
                    // Rock only where the fill left air, fluid or loose ground: a block of the country's own rock is left
                    // exactly where it stands, so the pit never repaints the plateau it is cut into.
                    case RUBBLE,SEAL -> {
                        if(old.isAir()||!old.getFluidState().isEmpty()) {
                            store.set(bx,y,bz,rock.at(bx,y,bz));
                            if(code==Tiankengs.Block.SEAL&&old.isAir()) filled.add(y);
                        }
                    }
                    case PLUG -> {if(!old.getFluidState().isEmpty()) store.set(bx,y,bz,rock.at(bx,y,bz));}
                    default -> {}
                }
            }
            // A block of seal laid into air with air left over AND under it is not sealing anything: it is the one cell of
            // the ring a cave in the plateau happens to cross, and it stays behind as a lid a block thick over the cave,
            // hanging in the open. Taken back out, the cave keeps its mouth.
            for(int y:filled)
                if(store.get(bx,y-1,bz).isAir()&&store.get(bx,y+1,bz).isAir()) store.set(bx,y,bz,Blocks.AIR.defaultBlockState());
        }
    }
    /** The column's own top block ({@link org.realisticworldgen.planet.PlanetModel.Sample#top(int)}): the carve's upper
     *  bound, and the highest block the seal may fill. */
    public interface Ground {int height(int x,int z);}

    /** The dressing, run after the surface pass: the wall's bedded rock, the breakdown and its cover, the hanging garden on
     *  the wall, and the fall off the rim with the spring that feeds it. */
    public static void dress(Tiankengs pits,int minX,int minZ,int minY,int maxY,Ground ground,Rock rock,Store store) {
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            var column=pits.column(bx,bz);
            if(column==null) continue;
            int top=ground.height(bx,bz);
            for(int y=Math.max(minY,column.minY),hi=Math.min(maxY,column.maxY);y<=hi;y++) {
                var code=column.dress(y,top);
                if(code==Tiankengs.Block.KEEP) continue;
                var old=store.get(bx,y,bz);
                BlockState state=switch(code) {
                    case WALL,RUBBLE -> rock.at(bx,y,bz);
                    case BOULDER -> rock.at(bx,y,bz);
                    case SOIL -> Blocks.COARSE_DIRT.defaultBlockState();
                    case GRASS -> Blocks.GRASS_BLOCK.defaultBlockState();
                    case PODZOL -> Blocks.PODZOL.defaultBlockState();
                    case MOSS -> Blocks.MOSS_BLOCK.defaultBlockState();
                    case MUD -> Blocks.MUD.defaultBlockState();
                    case MOSS_CARPET -> Blocks.MOSS_CARPET.defaultBlockState();
                    case FERN -> Blocks.FERN.defaultBlockState();
                    case LARGE_FERN_LOWER -> Blocks.LARGE_FERN.defaultBlockState().setValue(DoublePlantBlock.HALF,DoubleBlockHalf.LOWER);
                    case LARGE_FERN_UPPER -> Blocks.LARGE_FERN.defaultBlockState().setValue(DoublePlantBlock.HALF,DoubleBlockHalf.UPPER);
                    case BUSH -> Blocks.BUSH.defaultBlockState();
                    case VINE -> null;
                    case GLOW_LICHEN -> null;
                    case HANGING_MOSS -> TepuiContent.HANGING_MOSS.defaultBlockState().setValue(HangingMossBlock.TIP,false);
                    case HANGING_MOSS_TIP -> TepuiContent.HANGING_MOSS.defaultBlockState().setValue(HangingMossBlock.TIP,true);
                    case WALL_FERN -> null;
                    case SPRING -> Blocks.WATER.defaultBlockState();
                    case FALL -> Blocks.WATER.defaultBlockState().setValue(net.minecraft.world.level.block.LiquidBlock.LEVEL,8);
                    default -> null;
                };
                // The three that have to look at the rock they cling to: a vine takes every side that has one, a wall fern
                // and a patch of glow lichen take one side each.
                if(state==null) {
                    int sides=pits.rockSides(column,y);
                    switch(code) {
                        case VINE -> state=vine(sides);
                        case GLOW_LICHEN -> state=lichen(sides);
                        case WALL_FERN -> state=wallFern(sides);
                        default -> {}
                    }
                    if(state==null) continue;
                }
                // The wall and the floor replace whatever is there; a plant only ever stands in air, and never in water.
                boolean plant=switch(code) {
                    case WALL,RUBBLE,BOULDER,SOIL,GRASS,PODZOL,MOSS,MUD -> false;
                    default -> true;
                };
                if(plant) {if(!old.isAir()) continue;}
                else if(old.isAir()) continue;
                if(state!=old) store.set(bx,y,bz,state);
                if(code==Tiankengs.Block.FALL||code==Tiankengs.Block.SPRING) store.flow(bx,y,bz);
            }
        }
    }

    /** North, south, east and west, in the order {@link Tiankengs#rockSides} reports them. */
    private static final Direction[] SIDES={Direction.NORTH,Direction.SOUTH,Direction.EAST,Direction.WEST};
    /** A vine on every side of the block the rule says has rock against it; null where none has. */
    private static BlockState vine(int sides) {
        BlockState state=Blocks.VINE.defaultBlockState();boolean any=false;
        for(int k=0;k<SIDES.length;k++) {
            if((sides&1<<k)==0) continue;
            state=state.setValue(VineBlock.getPropertyForFace(SIDES[k]),true);any=true;
        }
        return any?state:null;
    }
    /** Glow lichen on the first side that has rock against it. */
    private static BlockState lichen(int sides) {
        for(int k=0;k<SIDES.length;k++) if((sides&1<<k)!=0)
            return Blocks.GLOW_LICHEN.defaultBlockState().setValue(MultifaceBlock.getFaceProperty(SIDES[k]),true);
        return null;
    }
    /** A wall fern rooted in the first side that has rock against it. */
    private static BlockState wallFern(int sides) {
        for(int k=0;k<SIDES.length;k++) if((sides&1<<k)!=0)
            return TiankengContent.WALL_FERN.defaultBlockState().setValue(WallFernBlock.FACING,SIDES[k]);
        return null;
    }
}
