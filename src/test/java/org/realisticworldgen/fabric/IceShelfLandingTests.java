package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.IceShelves;

import static org.junit.jupiter.api.Assertions.*;

class IceShelfLandingTests {
    private static final int DRY=Integer.MIN_VALUE;
    private static final PlanetSites.Voxel YES=(x,y,z)->true;
    private static final PlanetSites.Voxel NO=(x,y,z)->false;
    private static final PlanetSites.Voxel UNEXPECTED=(x,y,z)->fail("unexpected biome lookup");

    private static IceShelves.At ice(IceShelves.Part part,boolean crack,int water) {
        var shelf=new IceShelves.Shelf(0,0,-64,-32,1,new int[]{1},1000,1,-100,-70,0,0);
        return new IceShelves.At(shelf,part,79.75,42,25,30,15,crack,null,water,0,false,0,null);
    }

    @Test void biomeAndLandingUseTheQuartOfTheFeetAboveTheIce() {
        var column=ice(IceShelves.Part.SHELF,false,DRY);
        // The ice ends in the previous vertical quart. Check the actual negative X/Z, too.
        assertEquals(new PlanetSites.Site(-64,80,-32,"front"),
                PlanetSites.shelfLanding(column,-64,-32,"front",
                        (x,y,z)->x==-62&&y==82&&z==-30,(x,y,z)->x==-64&&y==80&&z==-32));
        assertNull(PlanetSites.shelfLanding(column,-64,-32,"front",NO,UNEXPECTED));
        assertNull(PlanetSites.shelfLanding(column,-64,-32,"front",YES,NO));
    }

    @Test void onlyDryUnbrokenShelfIceCanReachTheBiomeCheck() {
        for(var part:IceShelves.Part.values()) if(part!=IceShelves.Part.SHELF)
            assertNull(PlanetSites.shelfLanding(ice(part,false,DRY),-64,-32,"",UNEXPECTED,UNEXPECTED));
        assertNull(PlanetSites.shelfLanding(null,-64,-32,"",UNEXPECTED,UNEXPECTED));
        assertNull(PlanetSites.shelfLanding(ice(IceShelves.Part.SHELF,true,DRY),-64,-32,"",UNEXPECTED,UNEXPECTED));
        assertNull(PlanetSites.shelfLanding(ice(IceShelves.Part.SHELF,false,79),-64,-32,"",UNEXPECTED,UNEXPECTED));
    }
}
