package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.*;

import static org.junit.jupiter.api.Assertions.*;

class RiverGoldTests {
    // Same two real bends as RiverReachSedimentTests. Supply only the named cell to
    // distinguish a channel crossing the boundary from a different lode in that tile.
    private static final PlanetModel MODEL=new PlanetModel(-8017371772679740918L,
            new PlanetConfig(4096,32,12,.7,1,.45,63,PlanetConfig.Topology.BOUNDED,true));

    private static class Layer extends ProspectingPanTests.Bar {
        final int source;
        Layer(int source) {this.source=source;}
        @Override public int cell(int x,int z) {return MODEL.grid.cellAt(x,z);}
        @Override public PlanetModel.Sample column(int x,int z) {return MODEL.column(x,z);}
        @Override public double gold(int cell) {return cell==source?.75:0;}
        @Override public int reach(int cell) {return cell==source?15:0;}
        @Override public double confluence(int cell) {return cell==source?.25:0;}
    }

    @Test void wetBarKeepsItsSupplyAndFiningAcrossTheGridLine() {
        int x=-1508,z=-375,owner=388;
        var grid=new Layer(owner);
        int y=grid.column(x,z).top(63);
        var river=new RiverGold(MODEL,grid);
        assertNotEquals(owner,grid.cell(x,z));
        assertEquals(owner,RiverTypes.where(MODEL,x,z).cell());
        assertEquals(owner,river.cell(x,z));
        assertNull(GoldPanning.reading(grid,x,y,z));
        var pan=StreamGarnet.bed(river,x,y,z,PlacerHost.COARSE).gold();
        assertNotNull(pan);
        assertEquals(PlacerGold.read(grid.seed(),x,z,.75,15,grid.traps(x,z,grid.column(x,z)),.25),pan);
        assertEquals(pan,GoldPanning.reading(river,x,y,z));
        assertNull(GoldPanning.reading(river,x,y-4,z));
        grid.boulder=true;
        assertNull(GoldPanning.reading(river,x,y,z));
    }

    @Test void crossingAnUnrelatedLodeCannotCreateAColour() {
        int x=795,z=1150;
        var grid=new Layer(MODEL.grid.cellAt(x,z));
        var river=new RiverGold(MODEL,grid);
        int y=grid.column(x,z).top(63);
        assertEquals(821,river.cell(x,z));
        assertNotEquals(821,grid.source);
        assertNotNull(GoldPanning.reading(grid,x,y,z));
        assertNull(GoldPanning.reading(river,x,y,z));
        assertNull(StreamGarnet.bed(river,x,y,z,PlacerHost.SAND).gold());
        assertSame(RiverGold.of(MODEL),RiverGold.of(MODEL));
        assertEquals(821,RiverGold.of(MODEL).cell(x,z));
    }

    @Test void noChangeOnBanksTidesPooledWaterOrDryMappedChannels() {
        int x=-1508,z=-375;
        for(var sample:new PlanetModel.Sample[]{water(63,63,.5),water(98,92,.5),
                water(Double.NaN,92,.5),water(92,Double.NaN,.5),water(92,92,1),water(89,89,.5)}) {
            var grid=new Layer(388) {
                @Override public PlanetModel.Sample column(int u,int v) {return sample;}
            };
            assertEquals(grid.cell(x,z),new RiverGold(MODEL,grid).cell(x,z));
        }
        assertEquals(MODEL.grid.cellAt(-1665,-358),RiverGold.of(MODEL).cell(-1665,-358));
    }

    private static PlanetModel.Sample water(double water,double river,double distance) {
        return new PlanetModel.Sample(89,water,.6,.1,.8,0,0,0,0,0,
                Sediment.VOLCANIC,0,0,distance,river,Double.NaN,0,0,0,0,0);
    }
}
