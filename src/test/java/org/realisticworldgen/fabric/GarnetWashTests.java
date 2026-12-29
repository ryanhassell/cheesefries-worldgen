package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.BeachGarnet.Wash.*;

class GarnetWashTests {
    @Test void onlyTheKnownWinningWashShowsGrainsWithoutALens() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var stock=new GoldPanSavedData();
        var first=BeachGarnet.claim(stock,847,51238,false);
        var second=BeachGarnet.claim(stock,847,51238,false);
        assertEquals(FRESH,first);
        assertEquals(WORKED,second);
        assertTrue(GoldPanning.showGarnetWash(first,false,false));
        assertFalse(GoldPanning.showGarnetWash(first,true,false));
        assertFalse(GoldPanning.showGarnetWash(first,false,true));
        assertFalse(GoldPanning.showGarnetWash(first,true,true));
        for(var wash:new BeachGarnet.Wash[]{null,second,CLEAR,BANDED,PICKED_OVER})
            assertFalse(GoldPanning.showGarnetWash(wash,false,false));
    }
}
