package org.realisticworldgen.fabric.bird;

import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.fabric.bird.BirdEggs.Species;
import org.realisticworldgen.fabric.mob.MobSpawns;
import org.realisticworldgen.planet.BoulderBody;
import org.realisticworldgen.planet.Ecoregions.Zone;
import org.realisticworldgen.planet.LandBoulders;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetModel;

/** LB-7b. One possible nest on a dry rockfall, carried from boulder placement to the nest pass. */
public record WrenLedge(BlockPos pos, BlockState rock, long seed) {
    public static boolean selected(LandBoulders.Body body) {
        return body.kind()==LandBoulders.Kind.ROCKFALL && body.width()>=5
                && Noise.unit(body.seed()^0x5d89498fa1972b43L)<.35;
    }

    // Rank the whole shape before clipping. Both chunks of a shared body agree on the
    // same shelf, and only its owner can inspect it. Leave a one-block rim for the wall and drop.
    public static WrenLedge pick(LandBoulders.Body body, Zone zone, BoulderBody.Voxels shape,
                                 int foot, BlockState rock, int minX, int minZ) {
        if(zone!=Zone.BADLANDS && zone!=Zone.WARM_SCRUB && zone!=Zone.HOT_THORN && zone!=Zone.MONTANE_ROCK) return null;
        long best=Long.MAX_VALUE;
        BlockPos choice=null;
        for(int[] face:shape.topFaces()) {
            int i=face[0], j=face[1], k=face[2], x=body.x()+i, z=body.z()+k;
            if(!NestGen.inside(0,0,x&15,z&15,1)) continue;
            boolean wall=false, drop=false;
            for(var d:Direction.Plane.HORIZONTAL) {
                int top=shape.highest(i+d.getStepX(),k+d.getStepZ());
                if(top>=j) wall=true;
                if(top<j-1) drop=true;
            }
            if(!wall || !drop) continue;
            long rank=Noise.mix(body.seed()^BoulderBody.pack(i,j,k));
            if(choice==null || rank<best) {
                best=rank;
                choice=new BlockPos(x,foot+j,z);
            }
        }
        if(choice==null || !NestGen.inside(minX,minZ,choice.getX(),choice.getZ(),1)) return null;
        return new WrenLedge(choice,rock,body.seed());
    }

    public void place(WorldGenLevel level, PlanetModel model, Predicate<Species> exists) {
        if(pos.getY()<=level.getMinY() || pos.getY()>=level.getMaxY()) return;
        int x=pos.getX(), z=pos.getZ();
        if(!available(new NestSites.LevelTerrain(level),level::getBlockState,
                MobSpawns.wrenWallColumn(model,x,z),MobSpawns.wetness(model,x,z))) return;
        level.setBlock(pos,state(BirdContent.BIRD_NEST.defaultBlockState(),exists),2);
    }

    // A clipped column, ore, moss top, lichen or later decoration vetoes this attempt.
    // A wild bird may clear a plant, but generated nests only replace air.
    boolean available(NestSites.Terrain terrain, Function<BlockPos,BlockState> read, boolean inRange, double wetness) {
        return inRange && wetness<MobSpawns.WREN_WETNESS
                && read.apply(pos.below())==rock && read.apply(pos).isAir() && read.apply(pos.above()).isAir()
                && NestSites.ledgeLegal(terrain,pos);
    }

    BlockState state(BlockState nest, Predicate<Species> exists) {
        double roll=Noise.unit(seed^0xbe014da7c35b1691L);
        // Half empty. Split the remaining half evenly between one, two and three eggs.
        int eggs=roll<.5 || !exists.test(Species.CANYON_WREN) ? 0 : 1+(int)((roll-.5)*6);
        return nest.setValue(BirdNestBlock.KIND,BirdNestBlock.Kind.LEDGE)
                .setValue(BirdNestBlock.SPECIES,Species.CANYON_WREN).setValue(BirdNestBlock.BUILT,BirdNestBlock.STAGES)
                .setValue(BirdNestBlock.HATCH,0).setValue(BirdNestBlock.EGGS,eggs);
    }
}
