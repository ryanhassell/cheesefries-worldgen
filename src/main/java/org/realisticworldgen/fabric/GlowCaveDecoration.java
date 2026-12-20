package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.realisticworldgen.planet.CaveRivers;
import org.realisticworldgen.planet.GlowCaves;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RiverCaveFeatures;
import org.realisticworldgen.planet.SubBiomes;
import java.util.List;

/** R200: glow-worm colonies on the ceilings of the passages {@link CaveRivers} carves. Places no water, carves
 *  nothing and never writes outside the chunk it is decorating.
 *
 *  This pass used to put a source block on the floor of every cave void inside the Luminescent Caves region, which
 *  is the floor of water reported from play. The river's water is now the carve's, laid once in the channel it
 *  cut, and this pass only hangs colonies, where {@link GlowCaves#colony} says glow-worms would hang them. Placement
 *  is read off the carved geometry rather than the biome, because the engine's biome lookup at a block is
 *  randomly zoomed between neighbouring quarts and would put colonies over dry rock at the passage edge. */
final class GlowCaveDecoration {
    static final ResourceKey<Biome> BIOME=ResourceKey.create(Registries.BIOME,
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"luminescent_caves"));
    private GlowCaveDecoration() {}

    static void place(WorldGenLevel level,ChunkAccess chunk,PlanetModel model,StructureManager structures,boolean details) {
        var caves=model.caveRivers();
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ(),sea=model.config.seaLevel();
        var features=RiverCaveFeatures.of(model);int[] featureBounds=features.yBounds(minX,minZ);
        List<BoundingBox> boxes=null;
        for(int z=minZ;z<minZ+16;z++) for(int x=minX;x<minX+16;x++) {
            var column=caves.column(x,z);
            boolean ordinary=column!=null&&column.carves()&&!column.open;
            if(!ordinary&&featureBounds.length==0) continue;
            var sample=model.column(x,z);
            if(!GlowCaves.climate(sample.height(),sample.temperature(),sample.moisture(),sea)) continue;
            if(boxes==null) boxes=structures.startsForStructure(chunk.getPos().x(),chunk.getPos().z(),structure->true).stream()
                    .filter(start->!start.getPieces().isEmpty()).map(start->start.getBoundingBox()).toList();
            if(ordinary) decorateColumn(level,column,model.seed,x,z,boxes);
            if(featureBounds.length>0) decorateLakeColumn(level,features,model,x,z,featureBounds,boxes);
        }
    }
    static int decorateLakeColumn(WorldGenLevel level,RiverCaveFeatures features,PlanetModel model,int x,int z,int[] bounds,List<BoundingBox> boxes) {
        int placed=0;
        for(int y=Math.min(level.getMaxY()-2,bounds[1]);y>=Math.max(level.getMinY()+2,bounds[0]);y--) {
            double chance=GlowCaves.lakeColony(model,features,x,y,z);if(chance<=0) continue;
            var pos=new BlockPos(x,y,z);
            if(!level.getBlockState(pos).isAir()||!rock(level.getBlockState(pos.above()))||protectedAt(pos,boxes)) continue;
            double roll=roll(model.seed,x,y,z);
            if(roll<chance) placed+=hang(level,pos,1+(int)(roll/chance*5));
        }
        return placed;
    }
    /** One carved column: a colony wherever an open ceiling block wins its roll against {@link GlowCaves#colony}. */
    static int decorateColumn(WorldGenLevel level,CaveRivers.Column column,long seed,int x,int z,List<BoundingBox> boxes) {
        int top=Math.min(level.getMaxY()-2,column.maxY),bottom=Math.max(level.getMinY()+2,column.level+3),placed=0;
        for(int y=top;y>=bottom;y--) {
            var pos=new BlockPos(x,y,z);
            if(!level.getBlockState(pos).isAir()||!rock(level.getBlockState(pos.above()))||protectedAt(pos,boxes)) continue;
            double roll=roll(seed,x,y,z);
            double chance=GlowCaves.colony(column,seed,x,y,z);
            if(roll<chance) placed+=hang(level,pos,1+(int)(roll/chance*5));
        }
        return placed;
    }
    /** The per-block roll. CaveRiverReportMain mirrors it, so the render and the world hang the same colonies. */
    static double roll(long seed,int x,int y,int z) {return SubBiomes.roll(seed^((long)y*0x9E3779B9L),x,z,0x610AFL);}

    static boolean protectedAt(BlockPos pos,List<BoundingBox> boxes) {
        var bounds=new BoundingBox(pos.getX(),pos.getY()-6,pos.getZ(),pos.getX(),pos.getY()+1,pos.getZ());
        return boxes.stream().anyMatch(box->box.intersects(bounds));
    }

    static int hang(WorldGenLevel level,BlockPos top,int wanted) {
        if(!rock(level.getBlockState(top.above()))
                ||!WorldgenContent.GLOW_WORMS.defaultBlockState().canSurvive(level,top)) return 0;
        int length=0;
        for(int i=0;i<Math.clamp(wanted,1,5);i++) {
            var pos=top.below(i);
            // Keep a gap above the floor or water; never consume the river's own source blocks.
            if(!level.getBlockState(pos).isAir()||!level.getBlockState(pos.below()).isAir()) break;
            length++;
        }
        for(int i=0;i<length;i++) set(level,top.below(i),WorldgenContent.GLOW_WORMS.defaultBlockState()
                .setValue(GlowWormBlock.TIP,i==length-1).setValue(GlowWormBlock.ROOT,i==0));
        return length;
    }
    static boolean rock(BlockState state) {
        // Air, fluid and anything that does not fill its block -- a colony just hung above, a plant -- are never rock.
        if(state.isAir()||!state.getFluidState().isEmpty()||!state.canOcclude()) return false;
        return !state.hasBlockEntity()&&(state.is(Blocks.STONE)||state.is(Blocks.DEEPSLATE)
                ||state.is(Blocks.ANDESITE)||state.is(Blocks.DIORITE)||state.is(Blocks.GRANITE)
                ||state.is(Blocks.TUFF)||state.is(Blocks.CALCITE)||state.is(SpeleoContent.KARST)||state.is(SpeleoContent.SKARN)
                ||state.is(RockContent.ROCKS_TAG));
    }
    private static void set(WorldGenLevel level,BlockPos pos,BlockState state) {level.setBlock(pos,state,2);}
}
