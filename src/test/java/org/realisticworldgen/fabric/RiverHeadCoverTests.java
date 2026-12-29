package org.realisticworldgen.fabric;

import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.RiverNetwork;
import org.realisticworldgen.planet.riverform.RiverFeatures;

import static org.junit.jupiter.api.Assertions.*;

class RiverHeadCoverTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static class Column implements RiverHeadDecoration.Canvas {
        final int x,z;
        final BlockState[] cells;
        boolean refuseRemoval;
        Column(int x,int z,Block plant) {
            this.x=x;this.z=z;
            var lower=plant.defaultBlockState();
            cells=new BlockState[]{Blocks.GRASS_BLOCK.defaultBlockState(),lower,
                    lower.hasProperty(DoublePlantBlock.HALF)?lower.setValue(DoublePlantBlock.HALF,DoubleBlockHalf.UPPER)
                            :Blocks.AIR.defaultBlockState()};
        }
        @Override public BlockState get(int x,int y,int z) {
            return this.x==x&&this.z==z&&y>=100&&y<=102?cells[y-100]:Blocks.AIR.defaultBlockState();
        }
        @Override public void set(int x,int y,int z,BlockState state) {
            assertEquals(this.x,x);
            assertEquals(this.z,z);
            if(refuseRemoval&&y==101&&state.isAir()) return;
            cells[y-100]=state;
        }
        void dress(boolean cold) {
            var site=new RiverHeadDecoration.Site(847,1,cold?RiverNetwork.Source.SNOWMELT:RiverNetwork.Source.SEEP,
                    cold?RiverFeatures.Kind.SNOW_HOLLOW:RiverFeatures.Kind.SEEP_MEADOW,false,
                    8,8,7,100,1,0,0,new double[]{1,8},new double[]{8,8},0,false,0,0,0,.23,.66,0);
            RiverHeadDecoration.decorate(this,(a,b)->100,0,0,List.of(site),List.of());
        }
    }

    @Test void dryReedKeepsItsFootAndMudOnBothBanks() {
        // Use replaceable cover with real bulrush properties in the frozen vanilla registry.
        var rush=new StateDefinition.Builder<Block,BlockState>(Blocks.SHORT_GRASS)
                .add(BulrushBlock.PART,BulrushBlock.WATERLOGGED)
                .create(Block::defaultBlockState,BlockState::new).any().setValue(BulrushBlock.WATERLOGGED,false);
        var foot=rush.setValue(BulrushBlock.PART,BulrushBlock.Part.BOTTOM);
        assertTrue(foot.canBeReplaced());
        for(boolean cold:List.of(false,true)) {
            var c=new Column(8,8,Blocks.AIR);
            c.cells[0]=Blocks.MUD.defaultBlockState();
            c.cells[1]=foot;
            c.cells[2]=rush.setValue(BulrushBlock.PART,BulrushBlock.Part.TOP);
            var original=c.cells.clone();
            c.dress(cold);
            assertArrayEquals(original,c.cells);
        }
        var skin=Blocks.PACKED_MUD.defaultBlockState();
        assertTrue(SubBiomeDecoration.SurfacePlants.keepBankRoot(foot,skin));
        assertTrue(SubBiomeDecoration.SurfacePlants.keepBankRoot(Blocks.SUGAR_CANE.defaultBlockState(),skin));
        assertFalse(SubBiomeDecoration.SurfacePlants.keepBankRoot(Blocks.SHORT_GRASS.defaultBlockState(),skin));
        assertFalse(SubBiomeDecoration.SurfacePlants.quicksandCover(foot));
    }

    @Test void glacierApronLeavesQuartziteShouldersAndKeepsOrdinaryRubble() {
        // Small 847, head 58345. Three actual shoulder and seam positions plus a cobble control.
        long seed=3561579519293885778L;
        var quartzite=Identifier.parse("realistic_worldgen:quartzite");
        var ordinary=Identifier.parse("minecraft:andesite");
        for(int[] pos:new int[][]{{6754,6310},{6762,6309},{6763,6309},{6754,6309}}) {
            int x=pos[0],z=pos[1];
            double roll=RiverHeadDecoration.roll(seed,x,z,1);
            var expected=x==6754&&z==6309?Blocks.COBBLESTONE:Blocks.GRAVEL;
            assertSame(expected.defaultBlockState(),RiverHeadDecoration.apronRubble(ordinary,roll));
            assertNull(RiverHeadDecoration.apronRubble(quartzite,roll));
        }
        assertNull(RiverHeadDecoration.apronRubble(ordinary,.72));
        assertSame(Blocks.COBBLESTONE.defaultBlockState(),RiverHeadDecoration.apronRubble(ordinary,.5));
        assertSame(Blocks.GRAVEL.defaultBlockState(),RiverHeadDecoration.apronRubble(Identifier.parse("other:quartzite"),.2));
    }

@Test void coldBankChecksTheFinishedBedBeforeLayingSnow() {
        // Both rolls at (3,11) place snow. The apron leaves this bed in place.
        for(boolean apron:List.of(false,true)) {
            var site=new RiverHeadDecoration.Site(847,1,apron?RiverNetwork.Source.GLACIER:RiverNetwork.Source.SNOWMELT,
                    apron?RiverFeatures.Kind.APRON:RiverFeatures.Kind.SNOW_HOLLOW,false,8,8,apron?8:7,100,1,0,0,
                    new double[]{1,8},new double[]{8,8},1,false,0,0,0,.23,.66,0);
            for(var bed:List.of(Blocks.STONE,Blocks.SNOW_BLOCK,Blocks.PACKED_ICE,Blocks.BLUE_ICE,Blocks.ICE)) {
                var c=new Column(3,11,Blocks.AIR);
                c.cells[0]=bed.defaultBlockState();
                RiverHeadDecoration.decorate(c,(x,z)->100,0,0,List.of(site),List.of());
                assertSame(bed.defaultBlockState(),c.cells[0]);
                if(bed==Blocks.STONE||bed==Blocks.SNOW_BLOCK)
                    assertEquals(2,c.cells[1].getValue(SnowLayerBlock.LAYERS).intValue());
                else assertTrue(c.cells[1].isAir(),site.look()+" on "+bed);
            }
            if(apron) {
                var rubble=new Column(4,11,Blocks.AIR);
                rubble.cells[0]=Blocks.PACKED_ICE.defaultBlockState();
                RiverHeadDecoration.decorate(rubble,(x,z)->100,0,0,List.of(site),List.of());
                assertTrue(rubble.cells[0].is(Blocks.COBBLESTONE));
                assertTrue(rubble.cells[1].is(Blocks.SNOW));
            }
        }
    }

    @Test void hollowSourceDoesNotStrandExistingSnowOnItsNewIceBed() {
        var c=new Column(8,8,Blocks.SNOW);
        c.dress(true);
        assertTrue(c.cells[0].is(Blocks.PACKED_ICE));
        assertTrue(c.cells[1].isAir());
        var denied=new Column(8,8,Blocks.SNOW) {
            @Override public void set(int x,int y,int z,BlockState state) {
                if(y!=100) super.set(x,y,z,state);
            }
        };
        var old=denied.cells.clone();
        denied.dress(true);
        assertArrayEquals(old,denied.cells);
    }

    @Test void meadowFernReplacesBothHalvesOfTheOldPlant() {
        for(var plant:List.of(Blocks.TALL_GRASS,Blocks.LARGE_FERN)) {
            var c=new Column(2,8,plant);
            c.dress(false);
            assertTrue(c.cells[1].is(Blocks.FERN));
            assertTrue(c.cells[2].isAir());
        }
    }

    @Test void snowHollowReadsShelterAcrossRillEvenAtChunkEdge() {
        // Same seed, offset and radius. Only the immutable ground on either side changes.
        var site=new RiverHeadDecoration.Site(847,1,RiverNetwork.Source.SNOWMELT,
                RiverFeatures.Kind.SNOW_HOLLOW,false,8,12,7,100,1,0,0,
                new double[]{1,8},new double[]{12,12},0,false,0,0,0,.23,.66,0);
        int checked=0;
        for(int x=4;x<=12;x++) {
            var pocket=new Column(x,15,Blocks.AIR);
            var ridge=new Column(x,15,Blocks.AIR);
            var flat=new Column(x,15,Blocks.AIR);
            var slope=new Column(x,15,Blocks.AIR);
            RiverHeadDecoration.decorate(pocket,(a,z)->100+Math.abs(z-15),0,0,List.of(site),List.of());
            RiverHeadDecoration.decorate(ridge,(a,z)->100-Math.abs(z-15),0,0,List.of(site),List.of());
            RiverHeadDecoration.decorate(flat,(a,z)->100,0,0,List.of(site),List.of());
            RiverHeadDecoration.decorate(slope,(a,z)->100+(z-15),0,0,List.of(site),List.of());
            assertArrayEquals(flat.cells,slope.cells);
            if(flat.cells[1].isAir()) {
                assertArrayEquals(flat.cells,pocket.cells);
                assertArrayEquals(flat.cells,ridge.cells);
                continue;
            }
            assertEquals(3,pocket.cells[1].getValue(SnowLayerBlock.LAYERS).intValue());
            assertEquals(1,ridge.cells[1].getValue(SnowLayerBlock.LAYERS).intValue());
            checked++;
        }
        assertTrue(checked>0);
    }

    @Test void coldGrooveAtChunkEdgeRemovesOnlyTheNowUnsupportedCover() {
        for(var plant:List.of(Blocks.FERN,Blocks.SHORT_GRASS,Blocks.LARGE_FERN,Blocks.TALL_GRASS)) {
            var c=new Column(0,8,plant);
            c.dress(true);
            assertTrue(c.cells[0].is(Blocks.STONE));
            assertTrue(c.cells[1].isAir());
            assertTrue(c.cells[2].isAir());
        }
        var outside=new Column(0,0,Blocks.LARGE_FERN);
        var original=outside.cells.clone();
        outside.dress(true);
        assertArrayEquals(original,outside.cells);
    }

    @Test void unrelatedUpperAndDeniedLowerAreLeftAlone() {
        var c=new Column(2,8,Blocks.TALL_GRASS);
        c.cells[2]=Blocks.CHEST.defaultBlockState();
        c.dress(false);
        assertTrue(c.cells[2].is(Blocks.CHEST));
        var denied=new Column(0,8,Blocks.TALL_GRASS);
        denied.refuseRemoval=true;
        denied.dress(true);
        assertTrue(denied.cells[1].is(Blocks.TALL_GRASS));
        assertTrue(denied.cells[2].is(Blocks.TALL_GRASS));
    }

    @Test void dryBoilProtectsABoxThatOnlyTouchesTheUpperHalf() {
        var boil=new RiverHeadDecoration.Boil(847,2,8,8,4);
        for(boolean protect:List.of(false,true)) {
            var c=new Column(8,8,Blocks.LARGE_FERN);
            var original=c.cells.clone();
            var box=new BoundingBox(8,102,8,8,102,8);
            RiverHeadDecoration.decorate(c,(x,z)->100,0,0,List.of(),List.of(boil),List.of(),protect?List.of(box):List.of());
            if(protect) assertArrayEquals(original,c.cells);
            else {
                assertTrue(c.cells[1].isAir());
                assertTrue(c.cells[2].isAir());
            }
        }
    }

    // Small 847, head 46633. Keep the last segment and the seeded roll, as in the actual wet-ended rill.
    private static RiverHeadDecoration.Site runoff(int wet) {
        return new RiverHeadDecoration.Site(-4076778884272173550L,46633,RiverNetwork.Source.RUNOFF_UPLAND,null,false,
                -5566.127595890626,3623.004131244348,0,81,.501943,.864901,0,
                new double[]{-5568.135367554005,-5566.127595890626},new double[]{3619.544528239994,3623.004131244348},
                wet,false,0,0,0,-.196559,.492576,.063266);
    }

    @Test void runoffDressesDryBanksAtTheFinalWetPointOnly() {
        var s=runoff(1);
        for(var c:List.of(new Column(-5568,3622,Blocks.AIR),new Column(-5567,3624,Blocks.AIR),
                new Column(-5565,3621,Blocks.AIR),new Column(-5566,3623,Blocks.WATER))) {
            RiverHeadDecoration.decorate(c,(x,z)->100,-5568,3616,List.of(s),List.of());
            assertTrue(c.cells[0].is(Blocks.GRASS_BLOCK));
            assertTrue(c.cells[1].is(switch(c.x) {
                case -5568 -> Blocks.FERN;
                case -5567 -> Blocks.MOSS_CARPET;
                case -5566 -> Blocks.WATER;
                default -> Blocks.AIR; // eligible roll beyond the radius
            }));
        }
    }

    @Test void wetEndpointKeepsCoverStructuresAndSeepPlansAndLeavesTheDryTailRuleAlone() {
        var s=runoff(1);
        var box=new BoundingBox(-5568,101,3622,-5568,101,3622);
        var plan=new SeepStart.Plan(46633,"run",-5568,3622,0,List.of(),java.util.Map.of(),List.of());
        for(var cover:List.of(Blocks.SNOW,Blocks.SHORT_GRASS,Blocks.FERN,Blocks.WATER)) {
            var c=new Column(-5568,3622,cover);
            var initial=c.cells.clone();
            RiverHeadDecoration.decorate(c,(x,z)->100,-5568,3616,List.of(s),List.of());
            assertArrayEquals(initial,c.cells);
        }
        var c=new Column(-5568,3622,Blocks.AIR);
        RiverHeadDecoration.decorate(c,(x,z)->100,-5568,3616,List.of(s),List.of(),List.of(),List.of(box));
        assertTrue(c.cells[1].isAir());
        RiverHeadDecoration.decorate(c,(x,z)->100,-5568,3616,List.of(s),List.of(),List.of(plan),List.of());
        assertTrue(c.cells[1].isAir());
        RiverHeadDecoration.decorate(c,(x,z)->100,-5568,3616,List.of(runoff(0)),List.of());
        assertTrue(c.cells[1].is(Blocks.FERN));
    }
}
