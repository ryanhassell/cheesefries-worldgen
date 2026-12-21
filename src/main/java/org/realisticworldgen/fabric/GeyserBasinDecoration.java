package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.Fluids;
import org.realisticworldgen.planet.GeyserBasins;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.SubBiomes;

import java.util.ArrayList;
import java.util.List;

/** R222. Lays a geyser basin's floor: the sinter sheet, the cones and their vents, the boiling pools and the bacterial
 *  bands round them.
 *
 *  Every block of every column is decided by {@link GeyserBasins} from the model alone, so a column on a chunk seam is
 *  built to the same plan whichever of the two chunks decorates first. Writes stay in the owning chunk.
 *  The order within a column is the ground's own: whatever the surface rules and vanilla's features left (grass, soil, a
 *  tree's foot) is replaced from the model's ground up to the sheet's level, the soil under it turns to sinter as the
 *  travertine apron's does, and the plant on top is cleared — a geyser basin is bare, hot, alkaline ground where nothing
 *  rooted lives.
 *
 *  What each cover is made of:
 *  the SHEET and a cone's flank are {@link GeyserContent#SILICEOUS_SINTER}; a VENT is {@link GeyserContent#GEYSER_VENT},
 *  the orifice, which is the only block in the world that erupts; the two bands round a pool are natural rock, the
 *  yellow of vanilla's sulfur and outside it the red of vanilla's cinnabar, the minerals hot water lays down as it cools,
 *  and the pool itself is VANILLA WATER over a sinter bed,
 *  because the blue of a hot spring is the deep clear water and not a material. Past the outline the sheet gives out as a
 *  ragged SKIN: the ground's own top block turned to sinter in patches, so the basin interfingers with the country
 *  instead of ending at a wall.
 *
 *  THE POOLS NEVER RUN, and that is a promise about blocks, so it is kept by the rule and the build together rather than
 *  by asking the world. The rule settles each pool as one body at its lowest sill ({@link GeyserBasins#water}); the
 *  build then makes every column that pool stands against solid to that height -- a claimed column from the world's
 *  ACTUAL ground up to its own top, wherever the noise left that ground (the first version built from the model's
 *  ground, two blocks over the real one at SMALL's first basin, and refused a column whose block under it was air,
 *  which left a mat standing in the air beside a full pool); and every other column beside a pool's water, claimed
 *  or not, in whichever chunk it stands, raised to the water's level ({@link #rim}). A pool beside a protected,
 *  unavailable or unsupported column ends in a solid bank of sinter. The blocked column itself is left alone. */
final class GeyserBasinDecoration {
    private GeyserBasinDecoration() {}

    /** What was laid over a chunk, for the in-memory block test. */
    record Laid(int sinter,int skin,int cones,int vents,int pools,int sulfur,int cinnabar) {}

    static Laid place(WorldGenLevel level,ChunkAccess chunk,PlanetModel model,StructureManager structures,List<BoundingBox> protectedBoxes) {
        var basins=GeyserBasins.of(model);
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        if(!basins.touches(minX,minZ)) return new Laid(0,0,0,0,0,0,0);
        // A pool's rim may stand in a neighbouring chunk, so the structures of the eight round this one bar it too, as
        // the travertine apron's do, read through StructureReach (a neighbour's reference may lie out of the region's reach).
        var boxes=new ArrayList<>(protectedBoxes);
        boxes.addAll(StructureReach.boxesAround(level,chunk,structures,false,false));
        int sinter=0,skin=0,cones=0,vents=0,pools=0,sulfur=0,cinnabar=0;
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            var f=basins.nearest(bx,bz);
            if(f==null||!basins.claims(f,bx,bz)) continue;
            switch(column(level,model,basins,f,bx,bz,boxes)) {
                case SHEET->sinter++;
                case SKIN->skin++;
                case CONE->cones++;
                case VENT->vents++;
                case POOL->pools++;
                case SULFUR->sulfur++;
                case CINNABAR->cinnabar++;
                case NONE->{}
            }
        }
        // And every column of this chunk a pool's water stands against, raised to hold it.
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) rim(level,basins,minX+x,minZ+z,boxes);
        return new Laid(sinter,skin,cones,vents,pools,sulfur,cinnabar);
    }

    /** How far under a column's top the build looks for the ground the noise actually left, and fills up from it. */
    static final int DEPTH=12;

    /** THE RIM: a column beside any pool's water, raised until it holds it. The pool's level is the rule's, read at the
     *  neighbour, so a column on a chunk's edge is raised to the same height whichever chunk is built first. A column
     *  that is itself standing water of that pool, or already solid to that height, is left as it is; one inside a
     *  structure is never touched, and its pool is refused ({@link #held}). */
    static void rim(WorldGenLevel level,GeyserBasins basins,int x,int z,List<BoundingBox> boxes) {
        int need=Integer.MIN_VALUE;
        for(var side:Direction.Plane.HORIZONTAL) {
            int nx=x+side.getStepX(),nz=z+side.getStepZ();
            var f=basins.nearest(nx,nz);
            if(f==null||!basins.pool(f,nx,nz)) continue;
            need=Math.max(need,basins.water(f,nx,nz));
        }
        if(need<=level.getMinY()||need>=level.getMaxY()-1) return;
        var own=basins.nearest(x,z);
        if(own!=null&&basins.pool(own,x,z)&&basins.water(own,x,z)>=need) return;
        for(var box:boxes) if(box.intersects(new BoundingBox(x,need-DEPTH,z,x,need+4,z))) return;
        int actual=ground(level,x,need,z);
        if(actual==Integer.MIN_VALUE||actual>=need||!unprotected(level,x,z,actual,need)) return;
        boolean sheet=own!=null&&basins.claims(own,x,z);
        var was=level.getBlockState(new BlockPos(x,actual,z));
        // The bank the pool stands against, raised in what it is made of: sinter in the basin, and outside it the
        // ground's own top over soil.
        var fill=sheet?GeyserContent.SILICEOUS_SINTER.defaultBlockState():Blocks.DIRT.defaultBlockState();
        var face=sheet||!soil(was)?fill:was;
        for(int y=actual+1;y<=need;y++) {
            var at=new BlockPos(x,y,z);
            set(level,at,y==need?face:fill);
            if(y-1==actual&&!sheet&&soil(was)&&!was.is(Blocks.DIRT)) set(level,at.below(),Blocks.DIRT.defaultBlockState());
        }
        clear(level,new BlockPos(x,need+1,z));
    }
    /** Whether a block holds water beside it: solid to the fluid engine and holding none of its own. */
    private static boolean solid(BlockState state) {
        return WorldgenContent.blocksMotion(state)&&state.getFluidState().isEmpty();
    }
    /** The top of the ground the noise actually left in a column, looked for from {@code from} down {@link #DEPTH}
     *  blocks, or MIN_VALUE where there is none that near. */
    private static int ground(WorldGenLevel level,int x,int from,int z) {
        for(int y=from;y>from-DEPTH&&y>=level.getMinY();y--) if(solid(level.getBlockState(new BlockPos(x,y,z)))) return y;
        return Integer.MIN_VALUE;
    }

    /** What one column's build laid, for the counts and the test. A pool crater no side would hold reports the sheet. */
    enum Built {NONE,SHEET,SKIN,CONE,VENT,POOL,SULFUR,CINNABAR}

    /** One claimed column, built whole from the model's ground up to the sheet's own level: the deposit, the soil under it
     *  turned to sinter, the pool's water where every side will hold it, and the plant on top cleared. Called for a column
     *  the rule claims and for no other. */
    static Built column(WorldGenLevel level,PlanetModel model,GeyserBasins basins,GeyserBasins.Field f,int bx,int bz,List<BoundingBox> boxes) {
        var cover=basins.cover(f,bx,bz);
        int ground=basins.ground(bx,bz),top=basins.top(f,bx,bz);
        if(Math.min(ground,top)<=level.getMinY()+6||Math.max(ground,top)>=level.getMaxY()-4) return Built.NONE;
        if(!buildable(level,boxes,bx,ground,top,bz)) return Built.NONE;
        if(cover==GeyserBasins.Cover.SKIN) return skin(level,model,bx,ground,bz)?Built.SKIN:Built.NONE;
        // The ground the noise ACTUALLY left, which is not the model's: the build fills up from it, so the column is
        // solid to its top whatever the interpolation did.
        int actual=ground(level,bx,Math.max(ground,top)+2,bz);
        if(actual==Integer.MIN_VALUE) return Built.NONE;
        int water=basins.water(f,bx,bz);
        boolean pool=water!=Integer.MIN_VALUE&&cover==GeyserBasins.Cover.POOL;
        int lip=cover==GeyserBasins.Cover.POOL?craterLip(ground,actual,pool?water:top):top;
        if(lip>level.getMaxY()-2||!canShape(level,bx,bz,ground,top,actual,lip,cover)) return Built.NONE;
        boolean held=pool&&held(level,basins,boxes,bx,top,water,bz);
        var face=switch(cover) {
            case VENT->GeyserContent.GEYSER_VENT.defaultBlockState();
            case SULFUR->Blocks.SULFUR.defaultBlockState();
            case CINNABAR->Blocks.CINNABAR.defaultBlockState();
            default->GeyserContent.SILICEOUS_SINTER.defaultBlockState();
        };
        var body=GeyserContent.SILICEOUS_SINTER.defaultBlockState();
        for(int y=Math.min(Math.min(ground,top),actual+1);y<=top;y++) set(level,new BlockPos(bx,y,bz),y==top?face:body);
        // The sheet is laid ON the ground, so the soil it buried goes with it: a basin floor is sinter to a few blocks
        // down, never grass under a stone lid.
        for(int d=1;d<=4;d++) {
            var below=new BlockPos(bx,Math.min(ground,top)-d,bz);
            if(!soil(level.getBlockState(below))) break;
            set(level,below,body);
        }
        // A pool is a HOLLOW, and a pool's top IS its bed: everything that stood over that bed comes out, the ground the
        // sheet was laid on and the plant that grew on it, whether water stands in it or not. A crater its own pool's
        // sill leaves dry is an EMPTY crater; leaving the old ground in it stood grass inside the sheet, under a lid of
        // sinter several blocks down, which is what the block test counted when the pools first settled to their sills.
        if(cover==GeyserBasins.Cover.POOL) {
            // A blocked wet cell must still retain the rest of its pool. Only a
            // naturally dry crater is left empty all the way down to the bed.
            var fill=held?Blocks.WATER.defaultBlockState():body;
            for(int y=top+1;y<=lip;y++)
                set(level,new BlockPos(bx,y,bz),pool&&y<=water?fill:Blocks.AIR.defaultBlockState());
            clear(level,new BlockPos(bx,lip+1,bz));
        } else clear(level,new BlockPos(bx,top+1,bz));
        if(cover==GeyserBasins.Cover.SINTER) hot(level,basins,f,bx,top,bz);
        if(held) return Built.POOL;
        return switch(cover) {
            case CONE->Built.CONE;
            case VENT->Built.VENT;
            case SULFUR->Built.SULFUR;
            case CINNABAR->Built.CINNABAR;
            default->Built.SHEET;
        };
    }

    /** VO-22. The blocks the fumarole layer lays, all of them from the BINDING BLOCK MAP: vanilla terracotta, sulfur, potent
     *  sulfur, sulfur spikes, magma_block, calcite and mud, plus the mud volcano family's bubbling grey mud for a pot's middle. */
    static BlockState hotBlock(GeyserBasins.Hot kind) {
        return switch(kind) {
            case NONE->null;
            case MAGMA->Blocks.MAGMA_BLOCK.defaultBlockState();
            case POTENT_SULFUR->Blocks.POTENT_SULFUR.defaultBlockState();
            case SULFUR->Blocks.SULFUR.defaultBlockState();
            case WHITE->Blocks.DYED_TERRACOTTA.white().defaultBlockState();
            case PLAIN->Blocks.TERRACOTTA.defaultBlockState();
            case YELLOW->Blocks.DYED_TERRACOTTA.yellow().defaultBlockState();
            case ORANGE->Blocks.DYED_TERRACOTTA.orange().defaultBlockState();
            case CALCITE->Blocks.CALCITE.defaultBlockState();
            case MUD->MudVolcanoBlocks.potMud();
            case MUD_BUBBLING->MudVolcanoBlocks.potBubbling();
        };
    }
    /** VO-22. Lays the fumarole layer on one plain sinter column whose top block is at {@code top}: the column's face becomes the
     *  hot block the rule names (a mouth of magma, sulfur, bleached terracotta, calcite), a sulfur column may carry a spike, and a
     *  mud pot is sunk one block into the sheet, filled with mud, its middle bubbling. A pot column beside a pool, or over a void,
     *  is laid flush instead of sunk, so a pit can never open a pool's wall. Per column and from the model alone, so the seam
     *  between two chunks is invisible. */
    static void hot(WorldGenLevel level,GeyserBasins basins,GeyserBasins.Field f,int x,int top,int z) {
        var kind=basins.hot(f,x,z);
        if(kind==GeyserBasins.Hot.NONE) return;
        var at=new BlockPos(x,top,z);
        var face=hotBlock(kind);
        if(kind==GeyserBasins.Hot.MUD||kind==GeyserBasins.Hot.MUD_BUBBLING) {
            boolean wet=false;
            for(var side:Direction.Plane.HORIZONTAL) {
                int nx=x+side.getStepX(),nz=z+side.getStepZ();
                if(basins.cover(f,nx,nz)==GeyserBasins.Cover.POOL) wet=true;
            }
            var under=level.getBlockState(at.below());
            if(!wet&&solid(under)) {
                set(level,at.below(),face);
                var deeper=level.getBlockState(at.below(2));
                if(solid(deeper)) set(level,at.below(2),MudVolcanoBlocks.potMud());
                set(level,at,Blocks.AIR.defaultBlockState());
                return;
            }
            set(level,at,MudVolcanoBlocks.potMud());
            return;
        }
        set(level,at,face);
        if(kind.crust()&&basins.spike(f,x,z)&&level.getBlockState(at.above()).isAir()) set(level,at.above(),VolcanoColumn.spike());
    }

    /** R222. The ragged skin of old sinter at the outline and at the zoom's edge of the biome: the ground's own top block
     *  turned to sinter in patches, the soil under it with it, and the plant on it cleared. Nothing under water, nothing on
     *  a block the decoration does not own. Returns whether a block was laid. */
    static boolean skin(WorldGenLevel level,PlanetModel model,int x,int ground,int z) {
        var base=new BlockPos(x,ground,z);
        var state=level.getBlockState(base);
        if(!SubBiomeDecoration.natural(state)||protectedCell(state)) return false;
        var above=base.above();
        if(!level.getBlockState(above).getFluidState().isEmpty()) return false;
        // Patches, so the sheet gives out in islands of old deposit rather than at a line.
        if(SubBiomes.patch(model.seed,x,z,0x6E7A5EL,9)<-.08) return false;
        var body=GeyserContent.SILICEOUS_SINTER.defaultBlockState();
        set(level,base,body);
        for(int d=1;d<=2;d++) {
            var below=base.below(d);
            if(!soil(level.getBlockState(below))) break;
            set(level,below,body);
        }
        clear(level,above);
        return true;
    }

    /** Whether a column can be built: outside every structure near by. */
    private static boolean buildable(WorldGenLevel level,List<BoundingBox> boxes,int x,int ground,int top,int z) {
        for(var box:boxes) if(box.intersects(new BoundingBox(x,Math.min(ground,top)-DEPTH,z,x,Math.max(ground,top)+4,z))) return false;
        return true;
    }
    private static int craterLip(int ground,int actual,int surface) {
        return Math.max(Math.max(ground,actual)+1,surface);
    }

    private static boolean canShape(WorldGenLevel level,int x,int z,int ground,int top,int actual,int high,GeyserBasins.Cover cover) {
        // Include the foundation so raising the surface cannot block a chest lid.
        // The mud pots on a sinter sheet can also cut two cells below the face.
        int low=Math.min(Math.min(ground,top),actual+1)-1;
        if(cover==GeyserBasins.Cover.SINTER) low=Math.min(low,top-2);
        return unprotected(level,x,z,low,high);
    }

    private static boolean protectedCell(BlockState state) {
        return SolverBlocks.protectedCell(state)||state.isSignalSource();
    }

    /** Structure boxes miss individual builds and unopened loot. Reject the entire cut or
     *  fill before writing. Its neighbour must reach the same decision before placing water. */
    private static boolean unprotected(WorldGenLevel level,int x,int z,int low,int high) {
        if(low<level.getMinY()||high>level.getMaxY()) return false;
        var pos=new BlockPos.MutableBlockPos();
        for(int y=low;y<=high;y++) {
            var state=level.getBlockState(pos.set(x,y,z));
            if(!state.isAir()&&protectedCell(state)) return false;
        }
        return true;
    }

    /** A modelled pool next door only holds water if that column can actually be built.
     *  Check its own build range and foundation, whether or not it has decorated yet. */
    private static boolean held(WorldGenLevel level,GeyserBasins basins,List<BoundingBox> boxes,int x,int poolBed,int water,int z) {
        for(var side:Direction.Plane.HORIZONTAL) {
            int nx=x+side.getStepX(),nz=z+side.getStepZ();
            if(!SubBiomeDecoration.SpringWall.available(level,x,z,nx,nz,poolBed,water)) return false;
            var nf=basins.nearest(nx,nz);
            int surface=nf!=null&&basins.pool(nf,nx,nz)?basins.water(nf,nx,nz):Integer.MIN_VALUE;
            if(surface>=water) {
                int base=basins.ground(nx,nz),bed=basins.top(nf,nx,nz);
                if(Math.min(base,bed)<=level.getMinY()+6||Math.max(base,bed)>=level.getMaxY()-4||!buildable(level,boxes,nx,base,bed,nz)) return false;
                int actual=ground(level,nx,Math.max(base,bed)+2,nz);
                if(actual==Integer.MIN_VALUE) return false;
                int high=craterLip(base,actual,surface);
                if(high>level.getMaxY()-2||!canShape(level,nx,nz,base,bed,actual,high,GeyserBasins.Cover.POOL)) return false;
                continue;
            }
            for(var box:boxes) if(box.intersects(new BoundingBox(nx,water-DEPTH,nz,nx,water+4,nz))) return false;
            // Ground within reach under the water's level beside it, for the rim to be raised on: a column over a void
            // is not built up out of nothing.
            int actual=ground(level,nx,water,nz);
            if(actual==Integer.MIN_VALUE||!unprotected(level,nx,nz,actual,water)) return false;
        }
        return true;
    }
    /** Clears a plant, snow or fallen leaves off the sheet. Returns whether anything went. */
    private static boolean clear(WorldGenLevel level,BlockPos above) {
        var cover=level.getBlockState(above);
        if(cover.isAir()||!cover.getFluidState().isEmpty()||protectedCell(cover)) return false;
        if(!cover.canBeReplaced()&&!cover.is(Blocks.SNOW)&&!cover.is(BlockTags.LEAVES)) return false;
        set(level,above,Blocks.AIR.defaultBlockState());
        var upper=level.getBlockState(above.above());
        if(upper.is(cover.getBlock())&&!protectedCell(upper)) set(level,above.above(),Blocks.AIR.defaultBlockState());
        return true;
    }
    private static boolean soil(BlockState state) {
        if(protectedCell(state)) return false;
        return state.is(BlockTags.DIRT)||state.is(BlockTags.GRASS_BLOCKS)||state.is(BlockTags.SAND)||state.is(Blocks.MUD)
                ||state.is(Blocks.GRAVEL)||state.is(Blocks.CLAY);
    }
    private static void set(WorldGenLevel level,BlockPos pos,BlockState state) {level.setBlock(pos,state,2);}
}
