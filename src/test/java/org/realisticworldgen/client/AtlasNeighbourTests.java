package org.realisticworldgen.client;

import java.util.BitSet;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AtlasNeighbourTests {
    @Test void sameReachAndRankAcrossStripEdgesAndPartialZoom() {
        var index=new AtlasPress.Neighbours();
        // Three close points, deliberately out of spatial order. The two at
        // exactly 27 layout units tie and must be considered in rank order.
        index.reset(512,27,3);
        index.add(0,81,54);
        index.add(1,27,54);
        index.add(2,54,Math.nextDown(54.0));
        index.add(3,245,54);
        assertArrayEquals(new int[]{0,1,2},index.near(54,54).stream().toArray());
        assertTrue(index.near(54,245).isEmpty());

        // A restored meadow can remove earlier peaks and renumber the rest.
        // A later zoom can revisit the larger grid after a smaller one.
        index.reset(186*.81,44,1);
        index.add(0,129.55,120.17);
        assertArrayEquals(new int[]{0},index.near(85.56,120.17).stream().toArray());
        index.reset(512,27,3);
        assertTrue(index.near(54,54).isEmpty());
        assertTrue(index.near(245,54).isEmpty());
    }

    @Test void densePageMatchesExhaustiveSearchWithoutVisitingDistantSites() {
        var index=new AtlasPress.Neighbours();
        for(double reach:new double[]{27,44,3.1*512/26}) {
            double extent=512*.91;
            index.reset(extent,reach,512);
            int total=48*48;
            double[] x=new double[total],y=new double[total];
            for(int i=0;i<total;i++) {
                int site=(i*719)%total;
                x[i]=(site%48+.25)*extent/48;
                y[i]=(site/48+.75)*extent/48;
                index.add(i,x[i],y[i]);
            }
            int visits=0,queries=0;
            for(int i=0;i<total;i+=17) {
                var expected=new BitSet();
                for(int j=0;j<total;j++)if(near(x[i]-x[j],y[i]-y[j],reach))expected.set(j);
                var actual=new BitSet();
                var matches=index.near(x[i],y[i]);
                for(int j=matches.nextSetBit(0);j>=0;j=matches.nextSetBit(j+1)) {
                    visits++;
                    if(near(x[i]-x[j],y[i]-y[j],reach))actual.set(j);
                }
                assertEquals(expected,actual);
                queries++;
            }
            assertTrue(visits<queries*total/5,"local search must skip most of a full page");
        }
    }

    private static boolean near(double dx,double dy,double reach) {
        return dx*dx+dy*dy<=reach*reach;
    }
}
