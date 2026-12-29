package org.realisticworldgen.fabric;

import com.mojang.serialization.JsonOps;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CrackingIceBlock;
import net.minecraft.world.level.block.LiquidBlock;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RiverCurrents;
import org.realisticworldgen.planet.RiverFlowChunk;
import org.realisticworldgen.planet.RiverFlowLaw;
import org.realisticworldgen.planet.RiverTypes;
import org.realisticworldgen.planet.riverform.RiverType;
import org.realisticworldgen.planet.Year;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.WinterIce.Stage.*;

class WinterIceTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void queryFollowsTheSavedSurfaceThroughThawAndRefreeze() {
        var p=new BlockPos(-1336,81,-5584);
        var thin=new WinterIce(WinterIce.column(p),p.getY(),FREEZING,0);
        var ice=thin.advance(WinterIce.FREEZE,-3,false);
        var mild=ice.advance(5000,1,false);
        var weak=mild.advance(5000+WinterIce.SOFTEN,1,false);
        var cold=weak.advance(weak.since()+1,-1,false);
        var saved=WinterIce.CODEC.encodeStart(JsonOps.INSTANCE,List.of(weak)).getOrThrow();
        var loaded=WinterIce.CODEC.parse(JsonOps.INSTANCE,saved).getOrThrow();
        var brittle=Blocks.BRITTLE_ICE.defaultBlockState();
        var ordinary=Blocks.ICE.defaultBlockState();
        assertTrue(SeasonalIceService.surfaceReport(loaded,p.above(),true,
                at->at.equals(p)?brittle:Blocks.AIR.defaultBlockState()).contains("thawing"));
        for(int age=0;age<=3;age++) {
            var cracked=brittle.setValue(CrackingIceBlock.AGE,age);
            assertTrue(SeasonalIceService.surfaceReport(loaded,p.above(),true,
                    at->at.equals(p)?cracked:Blocks.SNOW.defaultBlockState()).contains("thawing"));
        }
        assertTrue(SeasonalIceService.surfaceReport(List.of(cold),p,true,at->brittle).contains("forming"));
        assertTrue(SeasonalIceService.surfaceReport(List.of(ice),p,true,at->ordinary).contains("Ordinary ice"));
        assertTrue(SeasonalIceService.surfaceReport(List.of(mild),p,true,at->ordinary).contains("soften"));
        assertNull(SeasonalIceService.surfaceReport(loaded,p,true,at->ordinary));
        assertNull(SeasonalIceService.surfaceReport(loaded,p.east(),true,at->brittle));
        assertNull(SeasonalIceService.surfaceReport(loaded,p.above(),true,at->brittle));
        assertNull(SeasonalIceService.surfaceReport(List.of(),p,true,at->brittle));
        assertNull(SeasonalIceService.surfaceReport(loaded,p.above(),true,at->Blocks.STONE.defaultBlockState()));
    }

    @Test void openLakeRequiresAnExposedSource() {
        var p=new BlockPos(-5140,94,3196);
        var water=Blocks.WATER.defaultBlockState();
        var air=Blocks.AIR.defaultBlockState();
        assertTrue(SeasonalIceService.surfaceReport(List.of(),p,true,at->at.equals(p)?water:air).contains("Open water"));
        assertNull(SeasonalIceService.surfaceReport(List.of(),p,true,at->at.equals(p)?water.setValue(LiquidBlock.LEVEL,1):air));
        assertNull(SeasonalIceService.surfaceReport(List.of(),p,false,at->at.equals(p)?water:air));
        assertNull(SeasonalIceService.surfaceReport(List.of(),p,true,at->water));
        assertNull(SeasonalIceService.surfaceReport(List.of(),p,true,at->at.equals(p)?water:Blocks.ICE.defaultBlockState()));
    }

    @Test void onlyProperColdAndSlowChannelsCanStartFreezing() {
        assertTrue(WinterIce.starts(-1));
        assertFalse(WinterIce.starts(-.5));
        assertFalse(WinterIce.starts(0));
        assertFalse(WinterIce.starts(Double.NEGATIVE_INFINITY));
        assertFalse(WinterIce.starts(Double.NaN));
        assertTrue(SeasonalIceService.calmEnough(.012));
        assertFalse(SeasonalIceService.calmEnough(.0121));
        assertFalse(SeasonalIceService.calmEnough(Double.NaN));
    }

    @Test void aSlowReachDoesNotFreezeItsFastBank() {
        // Small 1, cascade at (3092,97,-3144). Only the speeds and scale key matter here.
        var columns=new RiverCurrents.Flow[256];
        columns[132]=new RiverCurrents.Flow(20400,20400,.375,1,0,0,0,RiverFlowLaw.RAPID_NONE,.034140535,97,97);
        var bank=RiverFlowChunk.of(193,-197,0,columns);
        assertTrue(SeasonalIceService.calmEnough(.003611746));
        assertFalse(SeasonalIceService.calmColumn(bank.sample(132,1),false));
        assertFalse(SeasonalIceService.calmColumn(bank.sample(132,.1),false));
        assertTrue(SeasonalIceService.calmColumn(bank.sample(132,.05),false));
        assertFalse(SeasonalIceService.calmColumn(null,false));
        assertTrue(SeasonalIceService.calmColumn(null,true));
    }

    @Test void slowWinterChannelKeepsOnlyItsGeothermalStationsOpen() {
        var stations=new RiverType[1][RiverTypes.STATIONS];
        java.util.Arrays.fill(stations[0],RiverType.MEANDERING);
        stations[0][10]=RiverType.GEOTHERMAL;
        var types=RiverTypes.ofStations(new int[]{15498},stations);
        var warm=new RiverCurrents.Current(15498,.625,1,0,.3,.00245,122,122);
        assertTrue(SeasonalIceService.calmEnough(warm.speedBlocksPerTick()));
        assertTrue(SeasonalIceService.geothermal(types,warm));
        assertFalse(SeasonalIceService.geothermal(types,new RiverCurrents.Current(15498,.6875,1,0,.3,.00245,122,122)));
        assertFalse(SeasonalIceService.geothermal(types,new RiverCurrents.Current(15499,.625,1,0,.3,.00245,122,122)));
    }

    @Test void aStandingLakeCanReachAcrossTheOutletCellBoundary() {
        var model=new PlanetModel(104,PlanetConfig.Size.SMALL.config());
        var edge=new BlockPos(-1348,81,-5594);
        var column=model.column(edge.getX(),edge.getZ());
        int lake=model.lakes.lake(model.grid.cellAt(-1336,-5584));
        assertTrue(lake>=0);
        assertEquals(-1,model.lakes.lake(model.grid.cellAt(edge.getX(),edge.getZ())));
        assertEquals(lake,model.lakeAt(edge.getX(),edge.getZ(),column.height()));
        assertFalse(RiverCurrents.of(model).at(edge.getX(),edge.getY(),edge.getZ()).present());
        var margin=SeasonalIceService.lakeMargin(model,edge,column);
        assertNotNull(margin);
        assertEquals(10347,margin.cell());
        assertNull(SeasonalIceService.lakeMargin(model,edge.above(),column));
        var water=Blocks.WATER.defaultBlockState();
        var air=Blocks.AIR.defaultBlockState();
        for(var at:List.of(edge,edge.above())) {
            String report=SeasonalIceService.surfaceReport(List.of(),at,
                    p->SeasonalIceService.lakeSurface(model,p),p->p.equals(edge)?water:air);
            assertNotNull(report);
            assertTrue(report.contains("Open water here"));
        }
        assertFalse(SeasonalIceService.lakeSurface(model,edge.above()));
        assertFalse(SeasonalIceService.lakeSurface(model,edge.below()));

        // A different channel crosses a lower basin. The footprint by itself is insufficient.
        var crossing=new BlockPos(-396,81,-5331);
        var higher=model.column(crossing.getX(),crossing.getZ());
        int below=model.lakeAt(crossing.getX(),crossing.getZ(),higher.height());
        assertTrue(below>=0);
        assertEquals(79,model.lakes.lakes().get(below).level());
        assertEquals(81,higher.water());
        assertFalse(RiverCurrents.of(model).at(crossing.getX(),crossing.getY(),crossing.getZ()).present());
        assertNull(SeasonalIceService.lakeMargin(model,crossing,higher));
        assertFalse(SeasonalIceService.lakeSurface(model,crossing));
        assertFalse(SeasonalIceService.lakeSurface(model,crossing.below(2)));
    }

    @Test void coldAndThawAlwaysPassThroughBrittleIce() {
        var thin=new WinterIce(6,62,FREEZING,0);
        assertSame(thin,thin.advance(WinterIce.FREEZE-1,-3,false));
        var thick=thin.advance(WinterIce.FREEZE,-3,false);
        assertEquals(SOLID,thick.stage());
        assertTrue(thick.stage().solid());
        var mild=thick.advance(Year.TICKS,6,false);
        assertEquals(SOFTENING,mild.stage());
        assertTrue(mild.stage().solid());
        assertSame(mild,mild.advance(mild.since()+WinterIce.SOFTEN-1,2,false));
        var weak=mild.advance(mild.since()+WinterIce.SOFTEN,2,false);
        assertEquals(THAWING,weak.stage());
        assertFalse(weak.stage().solid());
        assertSame(weak,weak.advance(weak.since()+WinterIce.MELT-1,1,false));
        assertNull(weak.advance(weak.since()+WinterIce.MELT,1,false));
    }

    @Test void coldSnapSpeedsHardeningButCannotSkipThinIceAndWarmSpellsResetIt() {
        var thin=new WinterIce(1,-5,FREEZING,0);
        assertSame(thin,thin.advance(WinterIce.DEEP_FREEZE-1,-15,true));
        assertEquals(SOLID,thin.advance(WinterIce.DEEP_FREEZE,-15,true).stage());
        assertSame(thin,thin.advance(WinterIce.DEEP_FREEZE,-1,false));
        var mild=thin.advance(WinterIce.FREEZE,1,false);
        assertEquals(THAWING,mild.stage());
        var renewed=mild.advance(mild.since()+100,-7,true);
        assertEquals(FREEZING,renewed.stage());
        assertSame(renewed,renewed.advance(renewed.since()+200,-7,true));
        var thick=renewed.advance(renewed.since()+WinterIce.FREEZE,-5,false);
        var brief=thick.advance(thick.since()+100,2,false);
        assertEquals(SOLID,brief.advance(brief.since()+50,-1,false).stage());
        assertSame(brief,brief.advance(Long.MAX_VALUE,Double.NaN,false));
        assertEquals(0,brief.advance(0,4,false).since());
    }

    @Test void aFullChunkPreservesEachLocalColumnHeightStageAndClockOnReload() {
        var chunk=new ChunkPos(-23,7);
        var entries=new ArrayList<WinterIce>();
        for(int i=0;i<256;i++) {
            var pos=new BlockPos(-368+i%16,i-53,112+i/16);
            var row=new WinterIce(WinterIce.column(pos),pos.getY(),WinterIce.Stage.values()[i%4],i+3200000000L);
            assertTrue(row.at(pos));
            assertFalse(row.at(pos.above()));
            assertEquals(pos,row.position(chunk));
            entries.add(row);
        }
        var encoded=WinterIce.CODEC.encodeStart(JsonOps.INSTANCE,List.copyOf(entries)).getOrThrow();
        assertEquals(entries,WinterIce.CODEC.parse(JsonOps.INSTANCE,encoded).getOrThrow());
        assertEquals(256,entries.stream().map(WinterIce::column).distinct().count());
    }
}
