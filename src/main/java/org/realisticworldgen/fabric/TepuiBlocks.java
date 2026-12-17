package org.realisticworldgen.fabric;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import org.realisticworldgen.planet.TepuiGround;
import org.realisticworldgen.planet.Tepuis;

/** R381. Turns {@link TepuiGround.Column}'s codes into block states and lays them into a chunk: the cap's quartzite under
 *  its black crust, the pools on the summit and the plants round them, the wall's ledges and their ferns, the fallen blocks
 *  of the talus and the forest floor between them, and the falls coming off the rim.
 *
 *  Nothing decides anything here. Every choice is the rule's, so the report draws exactly what the game builds. */
public final class TepuiBlocks {
    private TepuiBlocks() {}

    public interface Ground {int height(int x,int z);}
    /** Whether a summit pool beside this column stands at height y, so the block here is that pool's side. */
    static boolean holds(Tepuis tepuis,int x,int y,int z) {
        for(var side:Direction.Plane.HORIZONTAL) {
            var n=tepuis.column(x+side.getStepX(),z+side.getStepZ());
            if(n!=null&&n.pool>=y) return true;
        }
        return false;
    }
    public interface Store {BlockState get(int x,int y,int z);void set(int x,int y,int z,BlockState state);}

    /** Runs after the surface pass and before the carvers, which are masked over every column a tepui builds. A chunk no
     *  tepui reaches costs one bin lookup. */
    public static void build(Tepuis tepuis,int minX,int minZ,int minY,int maxY,Ground ground,Store store) {
        if(!tepuis.touches(minX,minZ)) return;
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            var column=tepuis.column(bx,bz);
            if(column==null) continue;
            int surface=ground.height(bx,bz);
            int top=Math.max(surface,column.ceiling());
            // Up to the air a fall hangs in, and no further: a curtain leaves the rim well over this column's own ground,
            // but only the handful of columns one actually crosses have anything up there.
            int lo=Math.max(minY,Math.min(Math.min(surface,column.ground)-TepuiGround.ROCK_DEPTH-1,column.lowest()));
            int hi=Math.min(maxY,Math.max(top+3,column.fallTop));
            for(int y=lo;y<=hi;y++) {
                var lay=column.at(y,surface);
                if(lay==TepuiGround.Lay.KEEP) continue;
                var old=store.get(bx,y,bz);
                switch(lay) {
                    case AIR -> {if(!old.isAir()) store.set(bx,y,bz,Blocks.AIR.defaultBlockState());}
                    // Rock is laid over rock and not into the cap's own hollows -- except where a summit pool beside it stands at
                    // this height: there the hollow is a hole in the pool's side, and the pool ran into it (SMALL's first tepui).
                    // Over the world's own ground there is no hollow of the cap's to keep: that is the tepui standing up out of
                    // ground worn lower than it, and it is laid whole.
                    case QUARTZITE -> {if(y>surface||(!old.isAir()||holds(tepuis,bx,y,bz))&&old.getFluidState().isEmpty()) store.set(bx,y,bz,TepuiContent.QUARTZITE.defaultBlockState());}
                    case CRUST -> {if(y>surface||(!old.isAir()||holds(tepuis,bx,y,bz))&&old.getFluidState().isEmpty()) store.set(bx,y,bz,TepuiContent.CRUSTED_QUARTZITE.defaultBlockState());}
                    // A fallen block stands in the air over the talus as well as in the ground it is half buried in, so it
                    // is laid over anything that is not already rock: that is the one thing a height field cannot hold.
                    case BOULDER -> {if(!old.is(TepuiContent.QUARTZITE)) store.set(bx,y,bz,TepuiContent.QUARTZITE.defaultBlockState());}
                    case PEAT -> store.set(bx,y,bz,WorldgenContent.PEAT.defaultBlockState());
                    case SOIL -> store.set(bx,y,bz,Blocks.DIRT.defaultBlockState());
                    case MOSS -> store.set(bx,y,bz,Blocks.MOSS_BLOCK.defaultBlockState());
                    case PODZOL -> store.set(bx,y,bz,Blocks.PODZOL.defaultBlockState());
                    case COARSE -> store.set(bx,y,bz,Blocks.COARSE_DIRT.defaultBlockState());
                    case WATER -> {if(old.isAir()||!old.getFluidState().isEmpty()) store.set(bx,y,bz,Blocks.WATER.defaultBlockState());}
                    // A fall, laid as the river's falls are (FallBlocks, PlanetChunkGenerator.layFall) and cut through whatever
                    // stood there: the notch's and the plunge pool's still water, the thin water leaving the lip -- flowing,
                    // one down from the still water feeding it -- the falling water the whole height, and the rock sealed
                    // under the pool. Every block of it is a fixed point of the fluid ticks, and the client's spray, mist
                    // and voice (R242) find its foot from these blocks as they find a river's.
                    case POOL -> {if(!old.is(Blocks.WATER)||!old.getFluidState().isSource()) store.set(bx,y,bz,Blocks.WATER.defaultBlockState());}
                    case SHEET -> store.set(bx,y,bz,Blocks.WATER.defaultBlockState().setValue(net.minecraft.world.level.block.LiquidBlock.LEVEL,1));
                    case FALL -> store.set(bx,y,bz,Blocks.WATER.defaultBlockState().setValue(net.minecraft.world.level.block.LiquidBlock.LEVEL,8));
                    case FILL -> {if(!old.is(TepuiContent.QUARTZITE)) store.set(bx,y,bz,TepuiContent.QUARTZITE.defaultBlockState());}
                    // Beside a plunge pool, at its levels: only a void -- air, a cave's, loose plants, any fluid -- is filled.
                    case SEAL -> {if(old.isAir()||!old.getFluidState().isEmpty()||old.canBeReplaced()) store.set(bx,y,bz,TepuiContent.QUARTZITE.defaultBlockState());}
                    case ROSETTE -> plant(store,bx,y,bz,TepuiContent.TEPUI_ROSETTE.defaultBlockState());
                    case PITCHER -> plant(store,bx,y,bz,TepuiContent.SUN_PITCHER.defaultBlockState());
                    case MOSS_CARPET -> plant(store,bx,y,bz,Blocks.MOSS_CARPET.defaultBlockState());
                    case FERN -> plant(store,bx,y,bz,Blocks.FERN.defaultBlockState());
                    case LARGE_FERN_LOWER -> plant(store,bx,y,bz,Blocks.LARGE_FERN.defaultBlockState());
                    case LARGE_FERN_UPPER -> plant(store,bx,y,bz,Blocks.LARGE_FERN.defaultBlockState()
                            .setValue(DoublePlantBlock.HALF,DoubleBlockHalf.UPPER));
                    case BUSH -> plant(store,bx,y,bz,Blocks.BUSH.defaultBlockState());
                    case GLOW_LICHEN -> lichen(store,bx,y,bz,column.wallFace(y));
                    case WALL_FERN -> wallFern(store,bx,y,bz,column.wallFace(y));
                    case HANGING_MOSS -> plant(store,bx,y,bz,TepuiContent.HANGING_MOSS.defaultBlockState());
                    case HANGING_MOSS_TIP -> plant(store,bx,y,bz,TepuiContent.HANGING_MOSS.defaultBlockState()
                            .setValue(net.minecraft.world.level.block.HangingMossBlock.TIP,true));
                    default -> {}
                }
            }
        }
    }
    /** Growth only ever stands in air, and only on something that holds it. */
    private static void plant(Store store,int x,int y,int z,BlockState state) {
        if(!store.get(x,y,z).isAir()) return;
        var below=store.get(x,y-1,z);
        if(below.isAir()||!below.getFluidState().isEmpty()) return;
        store.set(x,y,z,state);
    }
    /** The four horizontal sides, in the order {@link org.realisticworldgen.planet.TepuiGround.Column#wallFace} indexes. */
    private static final Direction[] SIDES={Direction.EAST,Direction.WEST,Direction.SOUTH,Direction.NORTH};
    /** Glow lichen is a mat on a face, so it needs a wall beside it rather than a floor under it. Which wall is the RULE's
     *  answer and never a read of the blocks already laid: a neighbouring column can be in the next chunk. */
    private static void lichen(Store store,int x,int y,int z,int face) {
        if(face<0||!store.get(x,y,z).isAir()) return;
        store.set(x,y,z,Blocks.GLOW_LICHEN.defaultBlockState()
                .setValue(net.minecraft.world.level.block.MultifaceBlock.getFaceProperty(SIDES[face]),true));
    }
    /** R268's wall fern, rooted in a crack of the face: it faces AWAY from the rock it grips, as that block's own state says. */
    private static void wallFern(Store store,int x,int y,int z,int face) {
        if(face<0||!store.get(x,y,z).isAir()) return;
        store.set(x,y,z,TiankengContent.WALL_FERN.defaultBlockState().setValue(WallFernBlock.FACING,SIDES[face].getOpposite()));
    }
}
