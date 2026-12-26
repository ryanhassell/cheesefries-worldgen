package org.realisticworldgen.fabric.bird;

import java.util.HashMap;
import java.util.function.Function;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.bird.NestGen.B;
import org.realisticworldgen.fabric.mob.MobSpawns;
import org.realisticworldgen.planet.BoulderBody.Voxels;
import org.realisticworldgen.planet.Ecoregions.Zone;
import org.realisticworldgen.planet.LandBoulderRock;
import org.realisticworldgen.planet.LandBoulders.Body;
import org.realisticworldgen.planet.LandBoulders.Kind;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.bird.BirdEggs.Species.CANYON_WREN;
import static org.realisticworldgen.fabric.bird.BirdNestBlock.*;

class WrenLedgeTests {
    private static BlockState stone,air,nest;

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        stone=Blocks.GRANITE.defaultBlockState();
        air=Blocks.AIR.defaultBlockState();
        // Same private state container as BirdNestBlockTests, including the kind this time.
        nest=new StateDefinition.Builder<Block,BlockState>(Blocks.STONE).add(KIND,EGGS,BUILT,HATCH,SPECIES)
                .create(Block::defaultBlockState,BlockState::new).any();
    }

    private static Body body(long seed,Kind kind,int width) {
        return new Body(seed,0,kind,0,8,width,seed,0,-8,0,7,15);
    }

    @Test void realRockfallShapeHasOneOwnerAndNoNeighbourReads() {
        int placed=0;
        for(int seed=0;seed<64;seed++) {
            var b=body(seed,Kind.ROCKFALL,9);
            if(!WrenLedge.selected(b)) continue;
            var shape=Voxels.of(LandBoulderRock.formOf(b));
            WrenLedge chosen=null;
            for(int minX:new int[]{-16,0}) {
                assertNull(WrenLedge.pick(b,Zone.COOL_FOREST,shape,70,stone,minX,0));
                var shelf=WrenLedge.pick(b,Zone.BADLANDS,shape,70,stone,minX,0);
                if(shelf==null) continue;
                assertNull(chosen,"a shared boulder got two nests");
                chosen=shelf;
                Function<BlockPos,BlockState> read=p->{
                    assertTrue(p.getX()>=minX && p.getX()<minX+16 && p.getZ()>=0 && p.getZ()<16);
                    int top=shape.highest(p.getX(),p.getZ()-8);
                    return p.getY()<=70+top ? stone : air;
                };
                var terrain=new NestGen.Synthetic(p->read.apply(p)==stone?B.STONE:B.AIR);
                assertTrue(shelf.available(terrain,read,true,.1));
                placed++;
            }
            var east=WrenLedge.pick(b,Zone.BADLANDS,shape,70,stone,0,0);
            var west=WrenLedge.pick(b,Zone.BADLANDS,shape,70,stone,-16,0);
            assertEquals(chosen,east==null?west:east);
            if(chosen==null) continue;
            assertTrue(chosen.badlandsHead());
            var member=new Body(b.id()+1,1,b.kind(),b.x(),b.z(),b.width(),b.seed(),b.t(),b.minX(),b.minZ(),b.maxX(),b.maxZ());
            int minX=chosen.pos().getX()&~15;
            assertFalse(WrenLedge.pick(member,Zone.BADLANDS,shape,70,stone,minX,0).badlandsHead());
            assertFalse(WrenLedge.pick(b,Zone.WARM_SCRUB,shape,70,stone,minX,0).badlandsHead());
        }
        assertTrue(placed>0,"no real rockfall shape offered a usable ledge");
    }

    @Test void residentWrenNeedsWarmBadlandsAndAnUnbrokenStoneWall() {
        var p=new BlockPos(-15,72,14);
        var shelf=new WrenLedge(p,stone,16,true);
        var blocks=new HashMap<BlockPos,B>();
        var wall=p.west();
        var terrain=new NestGen.Synthetic(at->{
            assertTrue((at.getX()>>4)==-1 && (at.getZ()>>4)==0);
            return blocks.getOrDefault(at,B.AIR);
        });
        double min=MobSpawns.WREN_COLDEST;
        blocks.put(wall.below(),B.STONE);
        blocks.put(wall.above(),B.STONE);
        assertFalse(shelf.residentWall(terrain,Biomes.BADLANDS,min),"gap at the shelf");
        blocks.put(wall,B.STONE);
        for(var key:java.util.List.of(Biomes.BADLANDS,Biomes.ERODED_BADLANDS,Biomes.WOODED_BADLANDS))
            assertTrue(shelf.residentWall(terrain,key,min));
        assertFalse(shelf.residentWall(terrain,Biomes.BADLANDS,Math.nextDown(min)));
        assertFalse(shelf.residentWall(terrain,Biomes.SAVANNA,min));
        assertFalse(shelf.residentWall(terrain,null,min));
        blocks.remove(wall.below());
        assertFalse(shelf.residentWall(terrain,Biomes.BADLANDS,min),"only two stones");
        blocks.put(wall.above(2),B.STONE);
        assertTrue(shelf.residentWall(terrain,Biomes.BADLANDS,min));
    }

    @Test void finishedTerrainAndWrenHabitatCanVetoAChosenShelf() {
        var p=new BlockPos(5,72,7);
        var shelf=new WrenLedge(p,stone,16);
        var blocks=new HashMap<BlockPos,BlockState>();
        blocks.put(p.below(),stone);
        blocks.put(p.north(),stone);
        Function<BlockPos,BlockState> read=at->blocks.getOrDefault(at,air);
        // Keep replaceable plants open to the ordinary finder. Generation must still leave them intact.
        var terrain=new NestGen.Synthetic(at->read.apply(at)==stone?B.STONE:B.AIR);
        assertTrue(shelf.available(terrain,read,true,.1));
        assertFalse(shelf.available(terrain,read,false,.1));
        assertFalse(shelf.available(terrain,read,true,MobSpawns.WREN_WETNESS));
        for(var obstacle:new Block[]{Blocks.GLOW_LICHEN,Blocks.WATER,Blocks.CHEST,Blocks.SHORT_GRASS}) {
            blocks.put(p,obstacle.defaultBlockState());
            assertFalse(shelf.available(terrain,read,true,.1));
        }
        blocks.remove(p);
        blocks.put(p.below(),Blocks.GOLD_ORE.defaultBlockState());
        assertFalse(shelf.available(terrain,read,true,.1));
        blocks.put(p.below(),stone);
        blocks.remove(p.north());
        assertFalse(shelf.available(terrain,read,true,.1));
        blocks.put(p.north(),stone);
        for(var side:new BlockPos[]{p.south(),p.west(),p.east()}) blocks.put(side.below(),stone);
        assertFalse(shelf.available(terrain,read,true,.1),"drop filled in");
    }

    @Test void aMinorityOfBodiesAndOnlyRegisteredClutches() {
        int selected=0,filled=0;
        for(int seed=0;seed<1024;seed++) {
            assertFalse(WrenLedge.selected(body(seed,Kind.ERRATIC,8)));
            assertFalse(WrenLedge.selected(body(seed,Kind.ROCKFALL,4)));
            if(!WrenLedge.selected(body(seed,Kind.ROCKFALL,5))) continue;
            selected++;
            var shelf=new WrenLedge(BlockPos.ZERO,stone,seed);
            assertEquals(0,shelf.state(nest,s->false).getValue(EGGS));
            var state=shelf.state(nest,s->s==CANYON_WREN);
            assertEquals(BirdNestBlock.Kind.LEDGE,state.getValue(KIND));
            assertEquals(CANYON_WREN,state.getValue(SPECIES));
            assertTrue(finished(state));
            assertEquals(0,state.getValue(HATCH));
            int eggs=state.getValue(EGGS);
            if(eggs==0) continue;
            filled++;
            assertTrue(eggs>=1 && eggs<=3);
            var tally=new NestGen.Tally();
            NestGen.run(tally,state.getValue(SPECIES),eggs,s->s==CANYON_WREN,RandomSource.create(seed));
            assertEquals(eggs,tally.chicks);
        }
        assertTrue(selected>300 && selected<410);
        assertTrue(filled>selected*.4 && filled<selected*.6);
    }
}
