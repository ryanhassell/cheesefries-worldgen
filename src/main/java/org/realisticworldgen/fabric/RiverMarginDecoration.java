package org.realisticworldgen.fabric;

import java.util.List;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.frog.FrogVariants;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.Fluids;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RiverMargins;
import org.realisticworldgen.planet.SubBiomes;

/** R473, R474. WHAT THE GENERATOR LAYS AT A RIVER'S EDGE: the reed beds, the lily pads and the flowering ones among
 *  them, the duckweed, and the frogs on the bank.
 *
 *  The rule -- which water is slack, sheltered, still, warm and fine-bedded enough to grow any of it -- is
 *  {@link RiverMargins}, read from the river model and nothing else. This is the block half: what the column's real
 *  water and ground turn out to be, and everything that is refused because they are not what the model said. It runs
 *  in the chunk-local decoration pass after vanilla's features, so a swamp's own lily pads are already down when the
 *  flowering ones are chosen among them.
 *
 *  <h2>Nothing laid here makes water run</h2>
 *  Every piece of it is laid so that the water is exactly the water that was there:
 *  <ul>
 *  <li>A reed standing IN the water is waterlogged, block for block, so the source it replaces is still a source.</li>
 *  <li>A reed standing at the waterline replaces AIR over the bank, and a plant of this mod that is not waterlogged is
 *      not in {@code #washed_away_by_fluids}, so it closes a face rather than opening one.</li>
 *  <li>A pad floats in the air block over the water and is never laid with water beside it at its own level -- which
 *      is the one thing that could wash it away and the one thing that would count as an open face (a lily pad IS in
 *      that tag, vanilla's and this one alike).</li>
 *  <li>The plant is laid WHOLE or not at all: every block it will stand in is looked at first.</li>
 *  <li>The silt a reed roots in is laid as a block of mud in the BED, under water that was already there, and never
 *      where a salmon's gravel is (over {@link Redds#LEAST_GRADE} the bed is left as it was).</li>
 *  </ul> */
final class RiverMarginDecoration {
    private RiverMarginDecoration() {}

    /** The water the reeds and the pads stand in, in blocks: {@link RiverMargins}'s own bands, so the census counts the
     *  columns the generator plants. */
    static final int PAD_SHALLOW=RiverMargins.PAD_SHALLOW,PAD_DEEP=RiverMargins.PAD_DEEP,REED_DEEP=RiverMargins.REED_DEEP;

    static void place(WorldGenLevel level,ChunkAccess chunk,PlanetModel model) {
        place(level,chunk,model,List.of());
    }

    static void place(WorldGenLevel level,ChunkAccess chunk,PlanetModel model,List<BoundingBox> protectedBoxes) {
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        boolean addFrogs=SupplementalSpawns.custom();
        double bestFrog=0;BlockPos frogSite=null;
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            var s=model.column(bx,bz);
            // The cheap gate first: the band either side of a channel, above the sea, unfrozen, on its river's own
            // water. A chunk with no river in it costs 256 column reads and nothing else.
            if(!RiverMargins.margin(model,s,bx,bz)) continue;
            var reach=RiverMargins.reach(model,bx,bz);
            if(reach==null) continue;
            if(RiverMargins.clayBank(reach,s.temperature(),s.moisture()))
                cutBank(level,chunk,bx,bz,(int)Math.floor(s.riverWater()),protectedBoxes);
            double reedDensity=RiverMargins.reed(model,s,reach);
            int height=RiverMargins.reedFromDensity(model.seed,bx,bz,reedDensity);
            // The water as the generator really built it, off the chunk: the top block of the column, and how deep the
            // water over the bed is. Heights.top, never a raw getHeight (R403).
            int top=Heights.top(chunk,Heightmap.Types.WORLD_SURFACE_WG,x,z);
            if(top<=level.getMinY()+6||top>=level.getMaxY()-8) continue;
            var surface=new BlockPos(bx,top,bz);
            boolean wet=level.getFluidState(surface).isSourceOfType(Fluids.WATER)&&level.getBlockState(surface.above()).isAir();
            int depth=0;
            if(wet) {
                // Features can put a water source in the old bank surface (e.g. a desert
                // well). Only use the river's own water plane, as in RiverMargins.marginDepth.
                if(!onWaterPlane(s,top)) continue;
                depth=1;
                while(depth<=PAD_DEEP+1&&level.getFluidState(surface.below(depth)).is(FluidTags.WATER)) depth++;
            } else if(!level.getFluidState(surface).isEmpty()||!level.getBlockState(surface.above()).isAir()
                    ||top<(int)Math.floor(s.riverWater())||top>(int)Math.floor(s.riverWater())+1
                    ||!beside(level,surface,(int)Math.floor(s.riverWater()))) {
                continue;// not this river's own waterline: nothing of the margin belongs on the column
            }
            var bed=wet?surface.below(depth-1).below():surface;
            if(height>0&&depth<=REED_DEEP&&reed(level,reach,bed,depth,height,protectedBoxes)) continue;
            if(wet&&depth>=PAD_SHALLOW&&depth<=PAD_DEEP
                    &&RiverMargins.lilyFromDensity(model.seed,bx,bz,RiverMargins.lily(model,s,reach))) {
                pad(level,model,s,surface.above(),bx,bz);
                continue;
            }
            // R380's duckweed keeps its place on the most sheltered margins of mild and warm country, over water the
            // pads have left open.
            if(wet&&depth>=1&&RiverMargins.duckweed(model.seed,s,reach,bx,bz)&&open(level,surface.above())) {
                set(level,surface.above(),WorldgenContent.DUCKWEED.defaultBlockState());
                continue;
            }
            // The best bank in the chunk for a frog: a column at the waterline of slack, sheltered water.
            if(addFrogs&&!wet) {
                double frog=RiverMargins.frogWater(model,s,reach);
                if(frog>bestFrog) {bestFrog=frog;frogSite=surface.above();}
            }
        }
        // R474. The flowering ones among the pads anything else has laid -- a swamp's own patch of lily pads, the
        // margin's above -- so a flowering pad is found where lily pads are found and never on its own.
        bloom(level,chunk,model);
        islandGrowth(level,chunk,model); // RT-25b
        if(frogSite!=null) frogs(level,model,frogSite,bestFrog);
    }

    /** Whether a column standing at the waterline really has this river's water beside it, at the WATER's level: the
     *  test that keeps a reed off a bank that merely happens to stand at the water's height somewhere else. A bank a
     *  block over the water counts -- the channel's rim is built a block above its water plane, so that is what most of
     *  a river's waterline IS, and a reed bed's foot is the wet ground at the edge as much as the shallows inside it. */
    private static boolean beside(WorldGenLevel level,BlockPos at,int y) {
        for(var d:Direction.Plane.HORIZONTAL) {
            var side=new BlockPos(at.getX()+d.getStepX(),y,at.getZ()+d.getStepZ());
            if(SubBiomeDecoration.sideAvailable(level,at,side)&&level.getFluidState(side).isSourceOfType(Fluids.WATER)) return true;
        }
        return false;
    }
    /** Air with nothing of its own in it: what a pad or a sprig of duckweed may be laid in. */
    private static boolean open(WorldGenLevel level,BlockPos at) {return level.getBlockState(at).isAir();}

    /** One bulrush on the margin, its foot on the bed (or on the wet ground at the waterline), each part waterlogged
     *  where it stands in the water, and the head always out of it. WHOLE OR NOT AT ALL, as the prairie pothole's reed
     *  bed is laid: every block it will stand in is looked at first, so no generated plant is a foot with no head or a
     *  stem cut off under a block. Returns whether a plant was laid. */
    private static boolean reed(WorldGenLevel level,RiverMargins.Reach reach,BlockPos bed,int depth,int height,List<BoundingBox> boxes) {
        var ground=level.getBlockState(bed);
        // The fines a slack margin settles, which is what a reed roots in. Only where the water IS slack: over a
        // salmon's own gradient the bed is gravel a redd is cut in (R397) and silt smothers a nest, so a reach that
        // steep keeps whatever bed it has and only grows reed where the ground already suits one.
        boolean root=BulrushBlock.wetGround(ground)||BulrushBlock.soil(ground);
        // A GRAVEL bed on a reach with any grade in it is a salmon's, and fines smother a nest (R397), so it is left
        // exactly as it was; sand, silt and the rock under them are silted wherever the water is slack enough to have
        // grown the bed at all, which is what a reed roots in.
        if(!root&&!maySilt(ground,bed,reach.gradient(),boxes)) return false;
        height=Math.max(height,depth+1);
        if(height>BulrushBlock.TALLEST) return false;
        var foot=bed.above();
        if(foot.getY()+height>level.getMaxY()-2) return false;
        // A raised bank can qualify as a river margin with the water a block below
        // its soil. A dry foot still needs water beside the soil or the foot.
        if(root&&depth==0&&!WorldgenContent.BULRUSH.state(BulrushBlock.Part.BOTTOM,false).canSurvive(level,foot)) return false;
        // Every block of the plant, before any of it is laid -- and before the bed is silted, so a refused plant leaves
        // nothing at all behind it.
        for(int i=0;i<height;i++) {
            var at=foot.above(i);
            var state=level.getBlockState(at);
            boolean water=level.getFluidState(at).isSourceOfType(Fluids.WATER);
            // Air, the water itself, or a SMALL WATER PLANT vanilla has already put in the river. Seagrass is the one
            // that matters: vanilla's own feature fills a river's shallows with it before this pass runs, and refusing
            // every column that held a blade meant a reed bed could only ever grow on the dry rim -- 0 waterlogged
            // plants in the first real generated world. A reed grows up through it, as a real bed does. Nothing tall is
            // orphaned by that: the plant is a contiguous run from the bed up and its head is always OUT of the water,
            // so anything rooted in the water is covered whole.
            boolean weed=water&&state.is(BlockTags.REPLACEABLE)&&!state.is(Blocks.WATER);
            if(!state.isAir()&&!(water&&state.is(Blocks.WATER))&&!weed) return false;
            if(water!=(i<depth)) return false; // never create or erase water when the depth is stale
        }
        if(!root) set(level,bed,Blocks.MUD.defaultBlockState());
        for(int i=0;i<height;i++) {
            var at=foot.above(i);
            set(level,at,WorldgenContent.BULRUSH.state(BulrushBlock.part(i,height),i<depth));
        }
        return true;
    }
    static boolean onWaterPlane(PlanetModel.Sample s,int top) {
        return top==Math.floor(Double.isFinite(s.water())?s.water():s.riverWater());
    }

    /** Sand includes brushable archaeology loot. A feature such as a well may have
     *  no structure box, so both the material and the location must be safe. */
    static boolean maySilt(BlockState ground,BlockPos bed,double gradient,List<BoundingBox> boxes) {
        if(SolverBlocks.protectedCell(ground)||!ground.getFluidState().isEmpty()||!silt(ground)) return false;
        if(gradient>=Redds.LEAST_GRADE&&gravel(ground)) return false;
        for(var box:boxes) if(box.isInside(bed)) return false;
        return true;
    }

    /** The bed a slack margin turns to mud: the sand, gravel and stone a river lays, and nothing built.
     *
     *  THIS MOD'S OWN ROCK AND SAND COUNT. The first census off a real generated world found no reed standing in water
     *  anywhere, and the column that should have carried one had a bed of white terracotta over limestone -- which is
     *  what the lithology lays there, and neither is a vanilla stone, so the allowlist refused its own world's river
     *  beds. It is the mod's rocks, gravels and sands ({@link RockContent#ROCKS_TAG}, {@link RockContent#GRAVELS_TAG},
     *  {@code #sands}) and the terracottas of a clay bed, as well as vanilla's. */
    private static boolean silt(BlockState state) {
        return state.is(BlockTags.SAND)||state.is(Blocks.GRAVEL)||state.is(BlockTags.DIRT)||state.is(Blocks.CLAY)
                ||state.is(BlockTags.BASE_STONE_OVERWORLD)||state.is(BlockTags.TERRACOTTA)
                ||state.is(RockContent.ROCKS_TAG)||state.is(RockContent.GRAVELS_TAG)||state.is(RockContent.SANDS_TAG);
    }
    /** A salmon's gravel: vanilla's and this mod's alike. On a reach with any grade in it the bed is the gravel a redd
     *  is cut in (R397) and fines smother a nest, so it is left exactly as it was. */
    private static boolean gravel(BlockState state) {return state.is(Blocks.GRAVEL)||state.is(RockContent.GRAVELS_TAG);}
    /** A lily pad on the water's own top block, plain or flowering. Never with water beside it at its own level: that
     *  is water a step above this one, the pad would be washed away by it, and it is the one thing here that could
     *  leave an open face in a river ({@code #washed_away_by_fluids}). */
    private static void pad(WorldGenLevel level,PlanetModel model,PlanetModel.Sample s,BlockPos at,int x,int z) {
        if(!open(level,at)) return;
        for(var d:Direction.Plane.HORIZONTAL) {
            var side=at.relative(d);
            if(!SubBiomeDecoration.sideAvailable(level,at,side)||!level.getFluidState(side).isEmpty()) return;
        }
        set(level,at,RiverMargins.flowers(model.seed,x,z,s.temperature())?flowering(model,s,x,z)
                :Blocks.LILY_PAD.defaultBlockState());
    }
    /** A flowering pad's state: the colour the climate gives, and always CLOSED (SN-6b): generation reads no clock, and the
     *  pad's random tick opens it within minutes in its local summer, so a chunk written in any season is the same chunk. */
    static BlockState flowering(PlanetModel model,PlanetModel.Sample s,int x,int z) {
        return WorldgenContent.FLOWERING_LILY_PAD.defaultBlockState()
                .setValue(FloweringLilyPadBlock.PINK,RiverMargins.pink(model.seed,x,z,s.temperature()))
                .setValue(FloweringLilyPadBlock.OPEN,Boolean.FALSE);
    }
    /** R474. A few of the lily pads standing in this chunk are in flower -- a swamp's, a pond's, the margin's -- and
     *  which ones is the climate's answer, not this pass's: {@link RiverMargins#flowers}. A pad already flowering was
     *  laid by the margin above and is left alone. */
    private static void bloom(WorldGenLevel level,ChunkAccess chunk,PlanetModel model) {
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            // At TERRAIN status WORLD_SURFACE_WG can still point to the water that preceded
            // the pad. The live no-leaves map counts water but skips both pads and tree crowns.
            int y=Heights.free(chunk,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);
            var at=new BlockPos(minX+x,y,minZ+z);
            if(!chunk.getBlockState(at).is(Blocks.LILY_PAD)) continue;
            var s=model.column(minX+x,minZ+z);
            if(s.temperature()<RiverMargins.LILY_COLDEST) continue;
            if(!RiverMargins.flowers(model.seed,minX+x,minZ+z,s.temperature())) continue;
            set(level,at,flowering(model,s,minX+x,minZ+z));
        }
    }

    /** R473. The frogs on a bank, put down with the chunk as vanilla puts an animal down with one: rarely, on the
     *  waterline of slack, sheltered water, one or two of them, of the variant the climate gives rather than the one
     *  the biome's name happens to carry. */
    private static void frogs(WorldGenLevel level,PlanetModel model,BlockPos at,double quality) {
        if(!(level instanceof net.minecraft.server.level.WorldGenRegion)) return;
        if(SubBiomes.roll(model.seed,at.getX(),at.getZ(),0xF206L)>=RiverMargins.FROG_CHUNK*quality) return;
        if(!level.getBlockState(at).isAir()||!level.getBlockState(at.above()).isAir()) return;
        var climate=RiverMargins.frogClimate(model.column(at.getX(),at.getZ()).temperature());
        var variant=level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.FROG_VARIANT)
                .getOrThrow(switch(climate) {
                    case COLD->FrogVariants.COLD;
                    case WARM->FrogVariants.WARM;
                    case TEMPERATE->FrogVariants.TEMPERATE;
                });
        int many=SubBiomes.roll(model.seed,at.getX(),at.getZ(),0xF207L)<.4?2:1;
        for(int i=0;i<many;i++) {
            var frog=EntityTypes.FROG.create(level.getLevel(),EntitySpawnReason.CHUNK_GENERATION);
            if(frog==null) return;
            frog.snapTo(at.getX()+.5+i*.3,at.getY(),at.getZ()+.5-i*.3,
                    (float)(SubBiomes.roll(model.seed,at.getX()+i,at.getZ(),0xF208L)*360),0);
            frog.finalizeSpawn(level,level.getCurrentDifficultyAt(at),EntitySpawnReason.CHUNK_GENERATION,null);
            frog.setComponent(net.minecraft.core.component.DataComponents.FROG_VARIANT,variant);
            level.addFreshEntity(frog);
        }
    }

    /** RT-25b. A neighbouring tree roll only nominates a side leaf. Water, a low bank or
     *  an obstruction can still prevent the tree, including one later in the column scan. */
    private static void islandGrowth(WorldGenLevel level,ChunkAccess chunk,PlanetModel model) {
        if(!MultiThreadPainter.anyMulti(model)) return;
        List<BlockPos> trunks=null,sides=null;
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            var s=model.column(bx,bz);
            if(s.channelDistance()>=1||!Double.isFinite(s.riverWater())) continue;
            var read=MultiThreadPainter.read(model,s,bx,bz);
            if(read==null||read.kind()!=RiverDecorPainters.Kind.ISLAND) continue;
            boolean beside=MultiThreadPainter.treeSite(model.seed,bx+1,bz)||MultiThreadPainter.treeSite(model.seed,bx-1,bz)
                    ||MultiThreadPainter.treeSite(model.seed,bx,bz+1)||MultiThreadPainter.treeSite(model.seed,bx,bz-1);
            var growth=MultiThreadPainter.growth(model.seed,read.kind(),s.height()-s.water(),bx,bz,beside);
            if(growth==MultiThreadPainter.Growth.NONE) continue;
            int top=Heights.top(chunk,Heightmap.Types.WORLD_SURFACE_WG,x,z);
            if(top<=level.getMinY()+6||top>=level.getMaxY()-10) continue;
            var ground=new BlockPos(bx,top,bz);
            if(!level.getFluidState(ground).isEmpty()||!level.getBlockState(ground).isFaceSturdy(level,ground,Direction.UP)) continue;
            var stack=MultiThreadPainter.stack(growth);
            if(growth==MultiThreadPainter.Growth.REED&&!stack[0].canSurvive(level,ground.above())) continue;
            boolean clear=true;
            for(int i=0;i<stack.length&&clear;i++) clear=stack[i]==null||level.getBlockState(ground.above(i+1)).isAir();
            if(!clear) continue;
            if(growth==MultiThreadPainter.Growth.CANOPY) {
                if(sides==null) sides=new java.util.ArrayList<>();
                sides.add(ground.above(stack.length));
                continue;
            }
            for(int i=0;i<stack.length;i++) if(stack[i]!=null) set(level,ground.above(i+1),stack[i]);
            if(growth==MultiThreadPainter.Growth.TREE) {
                if(trunks==null) trunks=new java.util.ArrayList<>();
                trunks.add(ground);
            }
        }
        if(trunks!=null&&sides!=null) finishCrowns(level,trunks,sides);
    }

    /** Only this chunk's planted trees can vouch for a persistent leaf. Looking across
     *  the border would depend on which neighbour was decorated first. */
    static void finishCrowns(WorldGenLevel level,List<BlockPos> trunks,List<BlockPos> sides) {
        var tree=MultiThreadPainter.stack(MultiThreadPainter.Growth.TREE);
        var canopy=MultiThreadPainter.stack(MultiThreadPainter.Growth.CANOPY);
        for(var leaf:sides) {
            for(var ground:trunks) {
                if(Math.abs(leaf.getX()-ground.getX())+Math.abs(leaf.getZ()-ground.getZ())!=1) continue;
                int dy=leaf.getY()-ground.getY();
                if(dy<1||dy>tree.length) continue;
                if(!level.getBlockState(ground.above(dy)).is(tree[dy-1].getBlock())) continue;
                if(level.getBlockState(leaf).isAir()) set(level,leaf,canopy[canopy.length-1]);
                break;
            }
        }
    }

    /** Replace only the exposed skin of an existing bank. A supported plant keeps its soil. */
    private static void cutBank(WorldGenLevel level,ChunkAccess chunk,int x,int z,int water,List<BoundingBox> boxes) {
        int top=Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR_WG,x&15,z&15);
        if(top<=water||top>water+8)return;
        for(int y=top;y>water;y--) {
            var at=new BlockPos(x,y,z);
            var state=level.getBlockState(at);
            if(!silt(state)||!state.getFluidState().isEmpty()||state.hasBlockEntity())continue;
            var above=level.getBlockState(at.above());
            if(!above.isAir()&&!above.isSolidRender())continue;
            if(boxes.stream().anyMatch(box->box.isInside(at)))continue;
            for(var side:Direction.Plane.HORIZONTAL) {
                var beside=at.relative(side);
                if(!SubBiomeDecoration.sideAvailable(level,at,beside)||!level.getBlockState(beside).isAir())continue;
                set(level,at,Blocks.CLAY.defaultBlockState());
                break;
            }
        }
    }

    private static void set(WorldGenLevel level,BlockPos at,BlockState state) {
        level.setBlock(at,state,net.minecraft.world.level.block.Block.UPDATE_NONE);
    }
}
