package org.realisticworldgen.fabric;

import java.util.List;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VillageMarginTests {
    private static BoundingBox column(int x,int z) {
        return new BoundingBox(x,61,z,x,69,z);
    }

    @Test void gapsCanRecoverButBuildingsAndPathColumnsStayProtected() {
        var house=new BoundingBox(17264,66,10416,17278,71,10430);
        var street=new BoundingBox(17267,65,10431,17278,84,10445);
        var elevated=new BoundingBox(17291,77,10450,17294,80,10454);
        var overlapping=new BoundingBox(17303,59,10469,17310,66,10477);
        var margin=new SubBiomeDecoration.VillageMargin(List.of(house,street,elevated),List.of(overlapping));
        assertTrue(margin.open(column(17280,10463)));
        assertTrue(margin.open(column(17307,10478)));
        assertFalse(margin.open(column(17264,10416)));
        assertFalse(margin.open(column(17278,10445)));
        assertFalse(margin.open(column(17292,10451)));
        assertFalse(margin.open(column(17303,10477)));
    }
}
