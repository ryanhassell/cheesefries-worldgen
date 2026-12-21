package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits.Type;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.VeinTraces.Step.*;

class VeinTracesTests {
    private static final int CENTRE=8+8*16;
    private static Deposit vein(double angle,double tilt) {
        return new Deposit(Type.EPITHERMAL_GOLD,84,8,8,74,29,55,1.7,angle,1,15,tilt,.16,true,true,null);
    }

    @Test void cumulativeTiltGoesUpDipAndStaysFaceConnected() {
        var path=new int[VeinTraces.MAX_STEPS];
        for(double angle:new double[]{0,Math.PI/4,Math.PI/2,Math.PI*.75}) for(double tilt:new double[]{-.44,0,.44}) {
            var d=vein(angle,tilt);
            int length=VeinTraces.route(d,CENTRE,(j,h)->h==6?SURFACE:ROCK,path);
            assertTrue(length>=6);
            int previous=CENTRE;
            for(int k=0;k<length;k++) {
                int sx=path[k]&15,sz=(path[k]>>4)&15,h=path[k]>>>8;
                int dx=sx-(previous&15),dz=sz-((previous>>4)&15),dy=h-(previous>>>8);
                assertTrue(dy>=0&&h>0);
                assertEquals(1,Math.abs(dx)+Math.abs(dz)+dy);
                previous=path[k];
            }
            int dx=(previous&15)-8,dz=((previous>>4)&15)-8;
            // Cross-strike v decreases as y rises. Strike u stays fixed to rounding.
            assertEquals(-6*tilt,-dx*d.sin+dz*d.cos,.71);
            assertEquals(0,dx*d.cos+dz*d.sin,.71);
        }
    }

    @Test void anyBlockedHopIncludingASidewaysTurnCancelsTheWholeTrace() {
        var d=vein(Math.PI/4,.42);
        var path=new int[VeinTraces.MAX_STEPS];
        int n=VeinTraces.route(d,CENTRE,(j,h)->h==6?SURFACE:ROCK,path);
        assertTrue(n>6);
        for(int k=0;k<n;k++) {
            int block=path[k];
            assertEquals(0,VeinTraces.route(d,CENTRE,(j,h)->
                    ((h<<8)|j)==block?BLOCKED:h==6?SURFACE:ROCK,new int[path.length]));
        }
        assertEquals(0,VeinTraces.route(d,CENTRE,(j,h)->ROCK,path));
    }

    @Test void stopsAtTheFirstSurfaceEvenWhenCrossingASlope() {
        var path=new int[VeinTraces.MAX_STEPS];
        var d=vein(0,.4);
        int n=VeinTraces.route(d,CENTRE,(j,h)->{
            assertEquals(1,h);
            return j==CENTRE?ROCK:SURFACE;
        },path);
        assertEquals(2,n);
        assertEquals((1<<8)|CENTRE,path[0]);
        assertEquals((1<<8)|(CENTRE-16),path[1]);
        assertEquals(1,VeinTraces.route(d,CENTRE,(j,h)->SURFACE,path));
    }

    @Test void chunkBoundariesFailClosedAndPlanetCopiesAgree() {
        var path=new int[VeinTraces.MAX_STEPS];
        for(int i:new int[]{0,15,240,255}) {
            var d=vein(Math.PI/2,(i&15)==0?-.4:.4);
            assertEquals(0,VeinTraces.route(d,i,(j,h)->{
                assertEquals(i,j);
                return ROCK;
            },path));
        }
        var a=vein(.94,-.39);
        var b=a.shifted(4096,-4096);
        int[] copy=new int[path.length];
        java.util.Arrays.fill(path,0);
        VeinTraces.Check check=(j,h)->h==5?SURFACE:ROCK;
        assertEquals(VeinTraces.route(a,CENTRE,check,path),VeinTraces.route(b,CENTRE,check,copy));
        assertArrayEquals(path,copy);
    }
}
