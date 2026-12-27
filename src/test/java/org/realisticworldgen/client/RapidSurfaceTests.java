package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.surf.RapidSprayModel;
import org.realisticworldgen.surf.SurfField;
import org.realisticworldgen.surf.SurfSampler;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class RapidSurfaceTests {
    @Test void oldSurveyCannotKeepThrowingSprayAtAReplacedSurface() {
        var river=new SurfSampler() {
            public int waterTop(int x,int z) {
                if(Math.abs(z)>8||Math.abs(z)==3&&Math.abs(x)==2) return NONE;
                return x<0?70:68;
            }
            public int floorTop(int x,int z) {int t=waterTop(x,z);return t==NONE?71:t-2;}
            public int flags(int x,int z) {return ROCKY;}
        };
        var field=SurfField.build(river,-24,-24,48,63,1,0,0);
        var plan=RapidSprayModel.plan(field);
        var model=new RapidSprayModel();
        var rng=new Random(612);
        int[] hits=new int[3];
        for(int tick=0;tick<10;tick++) {
            var bid=model.want(plan,0,71,0,false,RapidSprayModel.Live.FIELD,(x,y,z)->true,tick);
            model.emit(Math.min(bid,40),rng::nextDouble,(kind,x,y,z,dx,dy,dz)->{
                int bx=(int)Math.floor(x),bz=(int)Math.floor(z);
                int i=field.index(bx,bz),top=river.waterTop(bx,bz);
                assertTrue(RapidSpray.matches(field,i,top,true));
                assertFalse(RapidSpray.matches(field,i,top,false)); // ice at the old water line
                assertFalse(RapidSpray.matches(field,i,top-2,false)); // drained
                assertFalse(RapidSpray.matches(field,i,66,true)); // lower, flat pool
                assertFalse(RapidSpray.matches(field,i,top+1,true)); // raised
                if(kind==RapidSprayModel.Kind.PUFF) hits[0]++;
                else if(dy==0&&top==68) hits[1]++; // a lip can straddle the lower tread
                else hits[2]++;
            });
        }
        for(int n:hits) assertTrue(n>0);
    }

    @Test void unchangedOpenDropIsNotMistakenForNewlyDrainedWater() {
        var field=SurfField.build(new SurfSampler() {
            public int waterTop(int x,int z) {return x<0?70:NONE;}
            public int floorTop(int x,int z) {return 66;}
            public int flags(int x,int z) {return z==0?UNLOADED:z==1?COVERED:ROCKY;}
        },-16,-16,32,63,1,0,0);
        int fall=field.index(0,-1);
        assertTrue(RapidSpray.matches(field,fall,66,false));
        assertFalse(RapidSpray.matches(field,fall,70,false));
        assertFalse(RapidSpray.matches(field,fall,66,true));
        assertFalse(RapidSpray.matches(field,field.index(-1,0),66,false));
        assertFalse(RapidSpray.matches(field,field.index(-1,1),70,true));
    }
}
