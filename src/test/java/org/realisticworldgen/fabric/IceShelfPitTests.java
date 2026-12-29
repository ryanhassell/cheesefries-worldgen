package org.realisticworldgen.fabric;

import java.util.Arrays;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BrittleIceBlock;
import net.minecraft.world.level.block.CrackingIceBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.IceShelves;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import static org.junit.jupiter.api.Assertions.*;

class IceShelfPitTests {
    private static final int SEA=63,MIN=-58,MAX=127;

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    // Each chunk is generated independently. Even a read across a seam fails.
    private static final class Plot implements IceShelfBlocks.Store {
        final int x0,z0;
        final BlockState[] blocks=new BlockState[256*(MAX-MIN+1)];
        Plot(int x0,int z0) {this.x0=x0;this.z0=z0;}
        private int index(int x,int y,int z) {
            if(x<x0||x>=x0+16||z<z0||z>=z0+16||y<MIN||y>MAX) fail("Outside the chunk");
            return (y-MIN)*256+(z-z0)*16+x-x0;
        }
        public BlockState get(int x,int y,int z) {
            var state=blocks[index(x,y,z)];
            return state!=null?state:(y<=SEA?Blocks.WATER:Blocks.AIR).defaultBlockState();
        }
        public void set(int x,int y,int z,BlockState state) {blocks[index(x,y,z)]=state;}
    }

    @Test void realShelfHasScatteredRoundedPitsWithOneBreakableLayerAndDryFloors() {
        var model=new PlanetModel(-8017371772679740918L,new PlanetConfig(
                4096,64,8,.70,1,.45,SEA,PlanetConfig.Topology.BOUNDED,true));
        var shelves=IceShelves.of(model);
        int x0=-768,z0=1360,width=144,height=112;
        int[][] drops=new int[height][width];
        int area=0,caps=0,deep=0,centres=0,max=0;
        for(int bz=z0;bz<z0+height;bz+=16) for(int bx=x0;bx<x0+width;bx+=16) {
            var plot=new Plot(bx,bz);
            IceShelfBlocks.build(shelves,bx,bz,MIN,MAX,SEA,(x,z)->(int)Math.floor(model.column(x,z).height()),plot);
            for(int z=bz;z<bz+16;z++) for(int x=bx;x<bx+16;x++) {
                var a=shelves.at(x,z);
                if(a==null) continue;
                if(a.part()==IceShelves.Part.SHELF) area++;
                int top=a.top();
                var cap=plot.get(x,top,z);
                // Include a lid seated one block below a solitary crest in all pit checks.
                if(cap.isAir()&&plot.get(x,top-1,z).is(Blocks.BRITTLE_ICE)) {
                    top--;
                    cap=plot.get(x,top,z);
                }
                if(!cap.is(Blocks.BRITTLE_ICE)) continue;
                caps++;
                assertEquals(IceShelves.Part.SHELF,a.part());
                assertFalse(a.crack()||a.melt()||a.lake()!=null||GlacierSurface.firmLane(a.shelf().seed(),x,z));
                assertTrue(a.front()>6&&plot.get(x,top+1,z).isAir());
                assertTrue(assertInstanceOf(BrittleIceBlock.class,cap.getBlock()).meltsInto().isAir());
                int floor=top-1;
                while(plot.get(x,floor,z).isAir()) floor--;
                assertTrue(floor>SEA&&floor-1>=a.keel());
                assertTrue(plot.get(x,floor,z).is(Blocks.BLUE_ICE));
                var under=plot.get(x,floor-1,z);
                assertTrue(under.is(Blocks.BLUE_ICE)||under.is(Blocks.PACKED_ICE)||under.is(Blocks.SNOW_BLOCK));
                int drop=drops[z-z0][x-x0]=top-floor;
                assertTrue(drop>=4&&drop<=22);
                if(cap.getValue(CrackingIceBlock.AGE)==CrackingIceBlock.MAX_AGE) {
                    centres++;
                    assertTrue(drop>=12);
                }
                if(drop>=12) deep++;
                max=Math.max(max,drop);
            }
        }
        assertTrue(area>14000&&caps>area*.03&&caps<area*.12,"capped "+caps+" of "+area);
        assertTrue(centres>caps/5&&deep>caps/2&&max>=18);

        // Count separate U-shaped cross sections with two shallower sides
        // and contiguous deep openings spanning independently built chunks.
        int bowls=0,seams=0;
        for(int[] row:drops) for(int i=1;i<width-1;i++) {
            if(row[i]==0||row[i-1]>0) continue;
            int start=i,deepest=0;
            while(i<width&&row[i]>0) {
                if(i%16==0&&row[i]>=12&&row[i-1]>=12) seams++;
                deepest=Math.max(deepest,row[i++]);
            }
            if(i-start>=5&&deepest>=14&&deepest>=Math.max(row[start],row[i-1])+3) bowls++;
        }
        assertTrue(bowls>30&&seams>5,"rounded sections "+bowls+", seam crossings "+seams);
    }

    @Test void aOneBlockCrestCannotLeaveAPitLidHangingInAir() {
        var model=new PlanetModel(-8017371772679740918L,new PlanetConfig(
                4096,64,8,.70,1,.45,SEA,PlanetConfig.Topology.BOUNDED,true));
        var shelves=IceShelves.of(model);
        int x=-694,z=1430;
        var plot=new Plot(-704,1424);
        IceShelfBlocks.build(shelves,-704,1424,MIN,MAX,SEA,(bx,bz)->model.column(bx,bz).top(SEA),plot);
        var crest=shelves.at(x,z);
        assertEquals(90,crest.top());
        for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) {
            int nx=x+d[0],nz=z+d[1];
            assertEquals(89,shelves.at(nx,nz).top());
            assertTrue(plot.get(nx,90,nz).isAir());
            assertFalse(plot.get(nx,89,nz).isAir());
        }
        assertTrue(plot.get(x,90,z).isAir(),"A suspended brittle cube had air on all six faces");
        var lid=plot.get(x,89,z);
        assertTrue(lid.is(Blocks.BRITTLE_ICE));
        assertEquals(1,lid.getValue(CrackingIceBlock.AGE));
        for(int y=88;y>80;y--) assertTrue(plot.get(x,y,z).isAir());
        assertTrue(plot.get(x,80,z).is(Blocks.BLUE_ICE));
        assertTrue(GlacierSurface.shelfHazard(shelves,crest,x,z,SEA));
    }

    @Test void wrappedShelfKeepsFirmSnowAndPitFloorsAcrossThePole() {
        var model=new PlanetModel(-8017371772679740918L,new PlanetConfig(
                4096,64,8,.70,1,.45,SEA,PlanetConfig.Topology.WRAPPED,true));
        var shelves=IceShelves.of(model);
        var a=wrappedPlot(shelves,1024,2032);
        var b=wrappedPlot(shelves,1024,-2064);
        assertEquals(shelves.at(1031,2047),shelves.at(1031,-2049));
        assertTrue(b.get(1031,75,-2049).is(Blocks.POWDER_SNOW));
        assertSame(b.get(1031,75,-2049),a.get(1031,75,2047));
        assertArrayEquals(b.blocks,a.blocks);
        assertArrayEquals(a.blocks,wrappedPlot(shelves,-3072,-2064).blocks);

        var inner=wrappedPlot(shelves,1008,-2048);
        var outer=wrappedPlot(shelves,1008,2048);
        assertTrue(inner.get(1019,79,-2037).is(Blocks.BRITTLE_ICE));
        assertTrue(inner.get(1019,78,-2037).isAir());
        assertArrayEquals(inner.blocks,outer.blocks);
    }

    private static Plot wrappedPlot(IceShelves shelves,int x,int z) {
        var plot=new Plot(x,z);
        IceShelfBlocks.build(shelves,x,z,MIN,MAX,SEA,
                (bx,bz)->shelves.model().column(bx,bz).top(SEA),plot);
        return plot;
    }

    @Test void nearSkipsThePreferredDriftAndKeepsTheFirmAlternative() {
        var model=new PlanetModel(-8017371772679740918L,new PlanetConfig(
                4096,64,8,.70,1,.45,SEA,PlanetConfig.Topology.BOUNDED,true));
        var plot=new Plot(-416,1344);
        IceShelfBlocks.build(IceShelves.of(model),-416,1344,MIN,MAX,SEA,
                (x,z)->model.column(x,z).top(SEA),plot);
        assertTrue(plot.get(-408,87,1344).is(Blocks.POWDER_SNOW));
        assertTrue(plot.get(-416,87,1344).is(Blocks.SNOW_BLOCK));

        var search=PlanetSites.kind("ice_shelf").search();
        var near=search.find(new PlanetSites.Query(model,-415.5,1336.5,16,3,Long.MAX_VALUE));
        var landing=near.hits().getFirst().site();
        assertEquals(-416,landing.x());
        assertEquals(1344,landing.z());
        assertEquals(88,landing.y());
        // Moving the origin east and north leaves only the powder candidate in range.
        var driftOnly=search.find(new PlanetSites.Query(model,-407.5,1328.5,16,3,Long.MAX_VALUE));
        assertTrue(driftOnly.sampledMiss());
    }

    @Test void thinOrObstructedIceIsLeftIntactEvenAtTheCentre() {
        var plot=new Plot(-672,1360);
        int x=-665,z=1365,top=89;
        long seed=0;
        while(seed<1000&&GlacierSurface.pitRadiusSquared(seed,x,z)>.1) seed++;
        assertTrue(seed<1000);
        Arrays.fill(plot.blocks,Blocks.PACKED_ICE.defaultBlockState());
        plot.set(x,top+1,z,Blocks.AIR.defaultBlockState());
        var before=plot.blocks.clone();
        assertFalse(GlacierSurface.pit(seed,x,top,z,top-9,SEA,plot));
        assertFalse(GlacierSurface.pit(seed,x,top,z,40,top-8,plot));
        assertArrayEquals(before,plot.blocks);
        for(var obstruction:new net.minecraft.world.level.block.Block[]{Blocks.WATER,Blocks.AIR,Blocks.STONE}) {
            plot.set(x,top-8,z,obstruction.defaultBlockState());
            before=plot.blocks.clone();
            assertFalse(GlacierSurface.pit(seed,x,top,z,40,SEA,plot));
            assertArrayEquals(before,plot.blocks);
        }
        plot.set(x,top-8,z,Blocks.PACKED_ICE.defaultBlockState());
        assertTrue(GlacierSurface.pit(seed,x,top,z,40,SEA,plot));
    }
}
