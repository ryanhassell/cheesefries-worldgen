package org.realisticworldgen.client;

import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AtlasPoolRunsTests {
    @Test void openWaterQueuesOnlyOneRunPerRow() {
        int n=384;
        byte[] water=new byte[n*n];
        Arrays.fill(water,(byte)1);
        int[] queue=new int[n];
        AtlasPress.classifyPools(n,22,water,queue);
        for(int y=0;y<n;y++) assertEquals(y*n,queue[y]);
        for(byte state:water) assertEquals(2,state);
    }

    @Test void diagonalsJoinButArrayRowWrapDoesNot() {
        byte[] shore={
                0,0,0,0,1,
                1,0,0,0,0,
                0,1,0,0,0,
                0,0,1,1,1,
                0,0,0,0,0};
        AtlasPress.classifyPools(5,4,shore,new int[shore.length]);
        assertEquals(3,shore[4]);
        assertEquals(2,shore[5]);
        assertEquals(2,shore[19]);
    }

    @Test void allFourByFourShapesAgreeWithPixelFloodAtEveryThreshold() {
        byte[] map=new byte[16],reference=new byte[16];
        int[] queue=new int[16];
        for(int bits=0;bits<65536;bits++) for(int span=1;span<=4;span++) {
            for(int p=0;p<16;p++) map[p]=reference[p]=(byte)(bits>>>p&1);
            compare(map,reference,queue,4,span);
        }
    }

    @Test void fragmentedShorelinesAndLongRunsReuseTheSameQueue() {
        var random=new Random(847);
        for(int n:new int[]{17,64,97}) {
            byte[] mask=new byte[n*n],reference=new byte[n*n];
            int[] queue=new int[mask.length];
            for(int pass=0;pass<20;pass++) {
                for(int p=0;p<mask.length;p++)
                    mask[p]=reference[p]=(byte)(random.nextInt(20)<pass?1:0);
                compare(mask,reference,queue,n,2+random.nextInt(n));
            }
        }
    }

    private static void compare(byte[] map,byte[] reference,int[] queue,int n,int span) {
        // Independent per-pixel, eight-way component walk with inclusive dimensions.
        for(int root=0;root<reference.length;root++) {
            if(reference[root]!=1) continue;
            int count=1,x0=n,y0=n,x1=0,y1=0;
            queue[0]=root;
            reference[root]=2;
            for(int i=0;i<count;i++) {
                int x=queue[i]%n,y=queue[i]/n;
                x0=Math.min(x0,x);x1=Math.max(x1,x);
                y0=Math.min(y0,y);y1=Math.max(y1,y);
                for(int dy=-1;dy<=1;dy++) for(int dx=-1;dx<=1;dx++) {
                    int u=x+dx,v=y+dy;
                    if(u<0||v<0||u>=n||v>=n||reference[v*n+u]!=1) continue;
                    queue[count++]=v*n+u;
                    reference[v*n+u]=2;
                }
            }
            if(x1-x0+1<=span&&y1-y0+1<=span) for(int i=0;i<count;i++) reference[queue[i]]=3;
        }
        AtlasPress.classifyPools(n,span,map,queue);
        if(!Arrays.equals(reference,map)) assertArrayEquals(reference,map,"n="+n+", span="+span);
    }
}
