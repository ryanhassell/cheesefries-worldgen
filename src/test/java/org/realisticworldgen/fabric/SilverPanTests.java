package org.realisticworldgen.fabric;

import com.mojang.serialization.JsonOps;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.*;

import static org.junit.jupiter.api.Assertions.*;

class SilverPanTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static PlacerGold.Reading bar() {
        var site=new PlacerTraps.Site(0,.5,-.3,.01,.8,0,0,0,1,0,0,0,0,0,0);
        return PlacerGold.read(5,-5,8,.75,4,site,0);
    }

    @Test void missesExhaustionAndADeadBranchCannotPaySilver() {
        assertTrue(GoldPanning.gold(Items.GOLD_NUGGET));
        assertTrue(GoldPanning.gold(Items.RAW_GOLD));
        var miss=PanYield.pan(bar(),PlacerHost.COARSE,1,.999,.5);
        var win=PanYield.pan(bar(),PlacerHost.COARSE,1,0,.5);
        var low=new PanYield.Pan(.1,PanYield.Colour.TRACE,true,PlacerTier.LEAN);
        assertFalse(miss.find());
        assertTrue(win.find());
        for(long seed=0;seed<1024;seed++) {
            assertFalse(GoldPanning.cofind(miss,1,seed));
            assertFalse(GoldPanning.cofind(low,1,seed));
            assertFalse(GoldPanning.cofind(win,0,seed));
        }
    }

    @Test void paleGrainsThinDownstreamOnTheSameGoldFind() {
        var pan=PanYield.pan(bar(),PlacerHost.COARSE,1,0,.5);
        int near=0,mid=0,far=0;
        for(long seed=0;seed<8192;seed++) {
            boolean a=GoldPanning.cofind(pan,179/255.0,seed);
            boolean b=GoldPanning.cofind(pan,66/255.0,seed);
            boolean c=GoldPanning.cofind(pan,13/255.0,seed);
            if(a) near++;
            if(b) {mid++;assertTrue(a);}
            if(c) {far++;assertTrue(b);}
        }
        assertTrue(near>160&&near<300);
        assertTrue(mid>50&&mid<125);
        assertTrue(far>0&&far<40);
    }

    @Test void oneSharedDrawSurvivesReloadAndTheBonusNeverDrawsAgain() {
        var data=new GoldPanSavedData();
        data.touch(100);
        var first=GoldPanning.plain(data.stock(),bar(),PlacerHost.COARSE,-5,8,100,0,.5);
        long win=-1;
        for(long seed=0;seed<1024;seed++) if(GoldPanning.cofind(first,179/255.0,seed)) {win=seed;break;}
        assertTrue(win>=0);
        assertEquals(.70,data.stock().stock(-5,8,100),1e-6);
        assertEquals(.85,data.stock().stock(-4,8,100),1e-6);
        assertEquals(5,data.stock().size());
        var json=GoldPanSavedData.CODEC.encodeStart(JsonOps.INSTANCE,data).getOrThrow();
        var saved=GoldPanSavedData.CODEC.parse(JsonOps.INSTANCE,json).getOrThrow();
        var next=GoldPanning.plain(saved.stock(),bar(),PlacerHost.COARSE,-5,8,100,0,.5);
        assertEquals(first.rEff()*.7,next.rEff(),1e-6);
        for(int i=0;i<6;i++) next=GoldPanning.plain(saved.stock(),bar(),PlacerHost.COARSE,-5,8,100,0,.5);
        assertTrue(next.pannedOut());
        assertFalse(GoldPanning.cofind(next,179/255.0,win));
    }
}
