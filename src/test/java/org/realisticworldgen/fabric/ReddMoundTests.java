package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.*;

class ReddMoundTests {
    private static final BlockPos PIT=new BlockPos(-5639,81,-3112);
    private static final int[] EAST={1,0};

    @Test void narrowBarStillTakesRoeWhenTheFirstOutlineHitsStone() {
        // Small 847. The center at x=-5638 is rock. The side pocket and
        // the far tip one block lower are the only usable mound cells.
        var pocket=PIT.east(2).north().below();
        var tip=PIT.east(3).below();
        for(int shape=0;shape<Redds.MOUNDS.length;shape++)for(int side:new int[]{1,-1}) {
            var probes=new HashSet<BlockPos>();
            var written=new ArrayList<BlockPos>();
            var first=Redds.layMound(PIT,EAST,shape,side,p->{
                assertTrue(probes.add(p));
                var lower=p.below();
                return lower.equals(pocket)||lower.equals(tip)?lower:null;
            },written::add);
            assertFalse(written.isEmpty());
            assertEquals(written.getFirst(),first);
            assertTrue(probes.size()<=7);
            assertEquals(shape==1&&side==-1?2:1,written.size());
        }
    }

    @Test void keepTheOriginalOutlineAndItsOrderEvenWhenOnlyPartFits() {
        for(int[] down:new int[][]{{1,0},{-1,0},{0,1},{0,-1}})
            for(int shape=0;shape<Redds.MOUNDS.length;shape++)for(int side:new int[]{1,-1}) {
                var expected=new ArrayList<BlockPos>();
                for(var p:Redds.MOUNDS[shape])if(p[0]>1)
                    expected.add(PIT.offset(down[0]*p[0]-down[1]*p[1]*side,0,down[1]*p[0]+down[0]*p[1]*side));
                var actual=new ArrayList<BlockPos>();
                var first=Redds.layMound(PIT,down,shape,side,p->expected.contains(p)?p:null,actual::add);
                assertEquals(expected,actual);
                assertEquals(expected.getFirst(),first);
            }
    }

    @Test void noRetryAfterDeniedWriteAndNoWritesWhenNoCellFits() {
        var denied=new ArrayList<BlockPos>();
        assertNull(Redds.layMound(PIT,EAST,0,1,p->p.equals(PIT.east(2))||p.equals(PIT.east(3))?p:null,
                p->{denied.add(p);return false;}));
        assertEquals(java.util.List.of(PIT.east(2)),denied);
        var visits=new HashSet<BlockPos>();
        assertNull(Redds.layMound(PIT,EAST,3,-1,p->{assertTrue(visits.add(p));return null;},
                p->fail("write on blocked bed")));
        assertEquals(7,visits.size());
    }
}
