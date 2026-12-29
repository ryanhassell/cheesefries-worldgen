package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.StonyDesert;
import org.realisticworldgen.planet.IceShelves;
import org.realisticworldgen.planet.SodaLakes;
import org.realisticworldgen.planet.Deposits;

import static org.junit.jupiter.api.Assertions.*;

class StonyDesertReachTests {
    @Test void aDryFractionalSiteCannotStraddleTheWashThatRemovesItsRoot() {
        var model=new PlanetModel(-8017371772679740918L,new PlanetConfig(16384,128,8,.5,.5,.45,63,
                PlanetConfig.Topology.BOUNDED,true,.25,0),p->{},true,true,true,true);
        IceShelves.configureFront(model,true);
        SodaLakes.configureInletBeds(model,false);
        Deposits.configureRareBeds(model,true);
        var desert=StonyDesert.of(model);
        var old=StonyDesertBlocks.candidate(model,301,248,desert);
        assertNotNull(old);
        assertEquals(old,StonyDesertBlocks.candidate(model,301,248,desert,false));
        int x=(int)Math.floor(old.x()),z=(int)Math.floor(old.z());
        assertEquals(2258,x);
        assertEquals(1861,z);
        assertEquals(0,desert.wash(old.x(),old.z()));
        double weight=desert.weight(model.column(x,z),x,z);
        assertEquals(StonyDesert.Cover.WASH,desert.cover(x+.5,z+.5,weight));
        for(int side:new int[]{x-1,x+1}) {
            assertTrue(old.courses(side+.5,z+.5)>0);
            assertTrue(desert.weight(model.column(side,z),side,z)>0);
            assertEquals(0,desert.wash(side+.5,z+.5));
        }
        assertNull(StonyDesertBlocks.candidate(model,301,248,desert,true));
        int valid=0;
        for(int iz=245;iz<=251;iz++) for(int ix=298;ix<=304;ix++) {
            var b=StonyDesertBlocks.candidate(model,ix,iz,desert);
            if(b!=null&&desert.wash(Math.floor(b.x())+.5,Math.floor(b.z())+.5)>0) continue;
            assertEquals(b,StonyDesertBlocks.candidate(model,ix,iz,desert,true));
            if(b!=null) valid++;
        }
        assertTrue(valid>0);
    }

    @Test void warpedPavementContinuesIntoTheLastRowOfThePreviousChunk() {
        var model=new PlanetModel(848,new PlanetConfig(4096,192,8,.5,.6,.45,63,
                PlanetConfig.Topology.WRAPPED,true,.25,0));
        var desert=StonyDesert.of(model);
        // The field bends back across z=20496. Its source cell is beyond the
        // two-cell shortcut on the north side, but both rows have real cover.
        for(int x=-1256;x<-1232;x++) for(int z=20495;z<=20496;z++) {
            var s=model.column(x,z);
            assertTrue(desert.weight(s,x,z)>0);
        }
        assertTrue(StonyDesertBlocks.reachesChunk(model,desert,-1264,20496));
        assertTrue(StonyDesertBlocks.reachesChunk(model,desert,-1248,20496));
        assertTrue(StonyDesertBlocks.reachesChunk(model,desert,-1264,20480));
        assertTrue(StonyDesertBlocks.reachesChunk(model,desert,-1248,20480));
        assertFalse(StonyDesertBlocks.reachesChunk(model,desert,0,0));
    }
}
