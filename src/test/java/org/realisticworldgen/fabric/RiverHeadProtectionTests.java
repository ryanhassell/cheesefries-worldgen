package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.RiverNetwork;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RiverHeadProtectionTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static final class Grid implements RiverHeadDecoration.Canvas {
        final Map<BlockPos,BlockState> cells=new HashMap<>();
        int writes;

        public BlockState get(int x,int y,int z) {
            return cells.getOrDefault(new BlockPos(x,y,z),y<=62?Blocks.STONE.defaultBlockState():Blocks.AIR.defaultBlockState());
        }

        public void set(int x,int y,int z,BlockState state) {
            assertTrue(x>=0&&x<16&&z>=0&&z<16);
            cells.put(new BlockPos(x,y,z),state);
            writes++;
        }
    }

    @Test void structureColumnsSurviveLakeAndBoilDressingWithoutASeepPlan() {
        var lake=new RiverHeadDecoration.Site(847,1,RiverNetwork.Source.LAKE,null,false,
                15,5,0,64,1,0,0,new double[]{15},new double[]{5},0,false,0,0,0,.5,.5,0);
        var boil=new RiverHeadDecoration.Boil(847,2,15,12,2);
        var g=new Grid();
        for(int z:List.of(5,6)) g.cells.put(new BlockPos(15,63,z),Blocks.WATER.defaultBlockState());
        var boxes=List.of(new BoundingBox(15,61,5,15,65,5),new BoundingBox(15,61,12,15,65,12),
                new BoundingBox(15,-31,6,15,-12,13));
        RiverHeadDecoration.decorate(g,(x,z)->62,0,0,List.of(lake),List.of(boil),List.of(),boxes);
        assertTrue(g.get(15,62,5).is(Blocks.STONE));
        assertTrue(g.get(15,62,12).is(Blocks.STONE));
        assertTrue(g.get(15,62,6).is(Blocks.COBBLESTONE));
        assertFalse(g.get(15,62,13).is(Blocks.STONE));
    }

    @Test void boilDoesNotRelineBlockEntitiesOrBedrockOutsideStructureBoxes() {
        for(var block:List.of(Blocks.BARREL,Blocks.SUSPICIOUS_GRAVEL,Blocks.SUSPICIOUS_SAND,Blocks.BEDROCK)) {
            var g=new Grid();
            g.cells.put(new BlockPos(15,62,5),block.defaultBlockState());
            var boil=new RiverHeadDecoration.Boil(847,2,15,5,2);
            RiverHeadDecoration.decorate(g,(x,z)->62,0,0,List.of(),List.of(boil));
            assertTrue(g.get(15,62,5).is(block),block.toString());
            assertTrue(g.writes>0);
        }
    }

    @Test void waterloggedBuildsBreakTheBubbleColumn() {
        for(var block:List.of(Blocks.CHEST,Blocks.POWERED_RAIL,Blocks.OAK_SLAB)) {
            var wet=block.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,true);
            assertFalse(RiverHeadDecoration.water(wet));
        }
        assertTrue(RiverHeadDecoration.water(Blocks.WATER.defaultBlockState()));
    }

    private static SeepStart.Plan channel() {
        var water=new SeepStart.Put(15,63,5,Blocks.WATER.defaultBlockState(),false);
        var cut=new SeepStart.Put(15,64,5,Blocks.AIR.defaultBlockState(),true);
        return new SeepStart.Plan(1,"run",15,5,0,List.of(water,cut),Map.of(SeepStart.key(14,5),63),List.of());
    }

    @Test void seepRefusesWholeColumnBeforeCutWaterOrSupportCanDestroyBlockEntities() {
        for(int y:List.of(62,63,64)) {
            var g=new Grid();
            g.cells.put(new BlockPos(15,y,5),(y==62?Blocks.PLAYER_HEAD:Blocks.CHEST).defaultBlockState());
            g.cells.put(new BlockPos(14,63,5),Blocks.CONDUIT.defaultBlockState());
            SeepStart.apply(g,channel(),0,0,List.of());
            assertEquals(0,g.writes,"block entity at "+y);
        }
    }

    @Test void seepStoneDoesNotCopyContainersIntoTheRim() {
        var g=new Grid();
        g.cells.put(new BlockPos(14,62,5),Blocks.BARREL.defaultBlockState());
        g.cells.put(new BlockPos(14,61,5),Blocks.ANDESITE.defaultBlockState());
        SeepStart.apply(g,channel(),0,0,List.of());
        assertTrue(g.get(14,62,5).is(Blocks.BARREL));
        assertTrue(g.get(14,63,5).is(Blocks.ANDESITE));
        assertTrue(g.get(15,63,5).is(Blocks.WATER));
        assertTrue(g.get(15,64,5).isAir());
    }
}
