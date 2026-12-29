package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.core.Direction;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PeatBogs;

/** R232. The blocks of a peat bog: {@link PeatBogs}'s column rule and layout translated into block states over any
 *  block store, so the generator lays a chunk's bogs and a test lays them in memory by the same code.
 *
 *  The peat body is {@code realistic_worldgen:peat} from the base of the deposit to a block under the surface; the
 *  surface itself is a sphagnum lawn, a red hummock, or bare peat where a hag or a gully wall has stripped the moss.
 *  A pool is vanilla water standing on a floor of bare peat, which is what makes bog water read black. Cotton grass
 *  stands on the lawns. Buried in the peat are the things a bog preserves: bog oak, the trunks of the forest the bog
 *  drowned, laid as vanilla dark oak because that is what a black waterlogged oak looks like and nothing is gained by
 *  a second one (R225); and suspicious peat, which is vanilla's brushable block over the mod's archaeology table.
 *  Stunted birch and pine stand on the drier margin.
 *
 *  Laid after the surface pass, so the soil the pass laid on the ground the bog grew over is buried by it rather than
 *  dressing it; before the carvers, which are masked over every column it builds, and before the features, which then
 *  see the bog's own surface as the ground. */
final class PeatBogBlocks {
    private PeatBogBlocks() {}
    /** Where the blocks are read and written; {@code brushable} is called after a suspicious block is set, so the
     *  generator can hand it its loot table and a test can count it without a block entity. */
    interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
        default void brushable(int x,int y,int z,long seed) {}
    }
    /** The archaeology this bog holds: bog bodies and their leather and cloth, the bog iron that grows round them, and
     *  the hoards and offerings that went into the water on purpose. */
    static final ResourceKey<LootTable> FINDS=ResourceKey.create(net.minecraft.core.registries.Registries.LOOT_TABLE,
            net.minecraft.resources.Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"archaeology/peat_bog"));

    static BlockState state(PeatBogs.Block code) {
        return switch(code) {
            case PEAT -> WorldgenContent.PEAT.defaultBlockState();
            case LAWN -> WorldgenContent.SPHAGNUM_MOSS.defaultBlockState();
            case HUMMOCK -> WorldgenContent.RED_SPHAGNUM.defaultBlockState();
            case BARE -> WorldgenContent.PEAT.defaultBlockState();
            case WATER -> Blocks.WATER.defaultBlockState();
            case COTTON -> WorldgenContent.COTTON_GRASS.defaultBlockState();
            case FIND -> WorldgenContent.SUSPICIOUS_PEAT.defaultBlockState();
            case OAK -> Blocks.DARK_OAK_LOG.defaultBlockState();
            case TRUNK -> Blocks.BIRCH_LOG.defaultBlockState();
            case LEAVES -> Blocks.BIRCH_LEAVES.defaultBlockState();
            case NONE -> null;
        };
    }
    private static BlockState log(PeatBogs.Tree tree) {
        return (tree==PeatBogs.Tree.PINE?Blocks.SPRUCE_LOG:Blocks.BIRCH_LOG).defaultBlockState();
    }
    private static BlockState leaves(PeatBogs.Tree tree) {
        return (tree==PeatBogs.Tree.PINE?Blocks.SPRUCE_LEAVES:Blocks.BIRCH_LEAVES).defaultBlockState()
                .setValue(BlockStateProperties.PERSISTENT,Boolean.FALSE).setValue(BlockStateProperties.DISTANCE,1);
    }

    private static boolean replaceable(BlockState old) {
        return old.isAir()||old.canBeReplaced()&&old.getFluidState().isEmpty();
    }

    // The peat pass can leave a flower in the intended moss layer. Refuse that cotton
    // column before changing the flower's soil or putting a second plant on its head.
    static boolean clear(Store store,int x,int z,int base,int surface,int top,boolean cotton) {
        for(int y=base;y<=top+2;y++) {
            var old=store.get(x,y,z);
            if(old.hasBlockEntity()||cotton&&y==top&&y>surface&&!replaceable(old)) return false;
        }
        return true;
    }

    /** Builds the bog in the sixteen columns at (minX, minZ). {@code ground} is each column's top solid block after the
     *  surface pass; the peat is laid from the model's own ground (or from that surface, whichever is lower, so no skin
     *  of soil is left under the deposit) up to the bog's top. A column standing in water the model does not know
     *  about, or holding a block entity anywhere the peat would reach, is left alone. Returns blocks written. */
    static long build(PeatBogs bogs,long planet,int minX,int minZ,int minY,int maxY,
                      java.util.function.IntBinaryOperator ground,Store store) {
        if(!bogs.touches(minX,minZ)) return 0;
        long written=0;
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            var column=bogs.column(bx,bz);
            if(column==null) continue;
            int surface=ground.applyAsInt(bx,bz);
            int top=Math.max(column.top,column.pool()?column.water:column.top);
            if(surface<=minY+4||top>=maxY-4) continue;
            if(!store.get(bx,surface+1,bz).getFluidState().isEmpty()) continue;
            int base=Math.max(minY+1,Math.min(surface,column.base));
            if(!clear(store,bx,bz,base,surface,top,column.cotton)) continue;
            // The body, then the surface, then what stands on it. Over the old ground the peat fills only what it can
            // push into: air, a plant, or the snow the surface rule laid.
            for(int y=base;y<=column.top;y++) {
                var old=store.get(bx,y,bz);
                if(y>surface&&!replaceable(old)) continue;
                BlockState laid=y==column.top&&!column.pool()?state(column.surface):WorldgenContent.PEAT.defaultBlockState();
                if(laid==old) continue;
                store.set(bx,y,bz,laid);written++;
            }
            if(column.pool()) for(int y=column.top+1;y<=column.water;y++) {
                var old=store.get(bx,y,bz);
                if(!old.isAir()&&!(old.canBeReplaced()&&old.getFluidState().isEmpty())) continue;
                store.set(bx,y,bz,Blocks.WATER.defaultBlockState());written++;
            }
            else {
                // Nothing the surface rule left standing survives being buried under peat; a tuft of cotton grass goes
                // on the lawns in its place.
                var over=store.get(bx,column.top+1,bz);
                boolean lawn=column.surface==PeatBogs.Block.LAWN||column.surface==PeatBogs.Block.HUMMOCK;
                if(column.cotton&&lawn&&(over.isAir()||over.canBeReplaced()&&over.getFluidState().isEmpty())) {
                    store.set(bx,column.top+1,bz,WorldgenContent.COTTON_GRASS.defaultBlockState());written++;
                } else if(!over.isAir()&&over.canBeReplaced()&&over.getFluidState().isEmpty()) {
                    store.set(bx,column.top+1,bz,Blocks.AIR.defaultBlockState());written++;
                }
            }
        }
        // The drowned forest, lying at the base of the peat where it fell, and the blocks a brush takes apart. Both are
        // read from the layout and placed against the peat top of their OWN column, so a run crossing a chunk border is
        // laid at the same height from both sides.
        for(var oak:bogs.oaks(minX,minZ,minX+15,minZ+15)) {
            var axis=oak.alongX()?Direction.Axis.X:Direction.Axis.Z;
            for(int i=0;i<oak.length();i++) {
                int bx=oak.x()+(oak.alongX()?i:0),bz=oak.z()+(oak.alongX()?0:i);
                if(bx<minX||bx>minX+15||bz<minZ||bz>minZ+15) continue;
                var column=bogs.column(bx,bz);
                if(column==null) continue;
                int y=column.top-oak.under();
                if(y<column.base||y>=column.top||y<=minY+1) continue;
                if(!store.get(bx,y,bz).is(WorldgenContent.PEAT)) continue;
                store.set(bx,y,bz,Blocks.DARK_OAK_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS,axis));written++;
            }
        }
        for(var find:bogs.finds(minX,minZ,minX+15,minZ+15)) {
            var column=bogs.column(find.x(),find.z());
            if(column==null) continue;
            int y=column.top-find.under();
            if(y<column.base||y>=column.top||y<=minY+1) continue;
            if(!store.get(find.x(),y,find.z()).is(WorldgenContent.PEAT)) continue;
            store.set(find.x(),y,find.z(),WorldgenContent.SUSPICIOUS_PEAT.defaultBlockState());written++;
            store.brushable(find.x(),y,find.z(),Noise.mix(planet^((long)find.x()*0x9E3779B97F4A7C15L)^((long)find.z()*0x632BE59BD9B4E019L)));
        }
        // The stunted trees on the margin: their foot is the peat top of their own column, so a crown cut by a chunk
        // border is drawn at the same height from either side.
        for(var tree:bogs.trees(minX-1,minZ-1,minX+16,minZ+16)) {
            var foot=bogs.column(tree.x(),tree.z());
            if(foot==null||foot.pool()) continue;
            for(int z=Math.max(minZ,tree.minZ());z<=Math.min(minZ+15,tree.maxZ());z++)
                for(int x=Math.max(minX,tree.minX());x<=Math.min(minX+15,tree.maxX());x++)
                    for(int y=foot.top+1;y<=foot.top+tree.height()+2;y++) {
                        if(y>=maxY-2) break;
                        var code=PeatBogs.tree(tree,foot.top,x,y,z);
                        if(code==PeatBogs.Block.NONE) continue;
                        var old=store.get(x,y,z);
                        if(!old.isAir()&&!(old.canBeReplaced()&&old.getFluidState().isEmpty())) continue;
                        store.set(x,y,z,code==PeatBogs.Block.TRUNK?log(tree.tree()):leaves(tree.tree()));written++;
                    }
        }
        return written;
    }

    static BlockPos pos(int x,int y,int z) {return new BlockPos(x,y,z);}
}
