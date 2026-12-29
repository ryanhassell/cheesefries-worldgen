package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.*;

import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

class GravelWashTests {
    // Small 847, 59462 to 59717. Only the latter retains a filled reach despite the weaker feed.
    @Test void onlyAVisibleMissInSettledShallowGravelGetsABoundedFall() {
        assertFalse(GravelWash.retaining(205.47108f,339.82388f,0,.11863245f,.02293116f));
        assertTrue(GravelWash.retaining(302.3229f,179.2951f,1.6192869f,.07550061f,.0031026f));
        assertFalse(GravelWash.retaining(2,2,1,2,1));
        assertFalse(GravelWash.retaining(2,0,1,2,1));
        assertFalse(GravelWash.retaining(2,1,0,2,1));
        assertFalse(GravelWash.retaining(2,1,1,0,0));
        assertFalse(GravelWash.retaining(2,1,1,1,2));

        var open=reading(0,0);
        var miss=PanYield.pan(open,PlacerHost.COARSE,1,.9999,.5);
        assertTrue(GravelWash.trace(miss,open));
        assertFalse(GravelWash.trace(miss,null));
        assertFalse(GravelWash.trace(miss,reading(.2,0)));
        assertFalse(GravelWash.trace(miss,reading(-.3,1)));
        assertFalse(GravelWash.trace(PanYield.pan(open,PlacerHost.COARSE,1,0,.5),open));
        assertFalse(GravelWash.trace(PanYield.pan(open,PlacerHost.COARSE,.2,.9999,.5),open));
        assertFalse(GravelWash.trace(PanYield.pan(null,PlacerHost.COARSE,1,.9999,.5),open));

        var bed=new BlockPos(-3743,74,6757);
        var hit=new Vec3(-3743,75,6758); // corner hit, flow diagonally towards that corner
        var out=new ArrayList<Vec3>();
        GravelWash.Grain sink=(x,y,z,dx,dy,dz)->{
            assertEquals(bed,BlockPos.containing(x,y-.2,z));
            assertTrue(dx<0&&dz>0&&dy>0);
            out.add(new Vec3(x,y,z));
        };
        for(var bad:new RiverFlowSample[]{null,flow(0,75,75),flow(.05f,74,75),flow(.05f,76,77),flow(.05f,75,77)})
            GravelWash.grains(ParticleStatus.ALL,bed,hit,bad,sink);
        GravelWash.grains(ParticleStatus.MINIMAL,bed,hit,flow(.05f,75,75),sink);
        assertTrue(out.isEmpty());
        GravelWash.grains(ParticleStatus.DECREASED,bed,hit,flow(.05f,75,75),sink);
        assertEquals(1,out.size());
        out.clear();
        GravelWash.grains(ParticleStatus.ALL,bed,hit,flow(.05f,75,76),sink);
        assertEquals(3,out.size());
        assertEquals(3,out.stream().distinct().count());
    }

    private static PlacerGold.Reading reading(double bend,double bar) {
        var site=new PlacerTraps.Site(59717,.5,bend,.017794,.784,0,0,0,bar,0,0,0,0,0,0);
        return PlacerGold.read(847,-3743,6757,216/255.,3,site,0);
    }

    private static RiverFlowSample flow(float speed,int lo,int hi) {
        return new RiverFlowSample(1,-.707f,.707f,speed,1,speed,0,-1,0,0,lo,hi);
    }
}
