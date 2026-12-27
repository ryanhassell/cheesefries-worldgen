package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AtlasSweepTests {
    @Test void repeatedAndChangingSumsMatchAnIndependentClampedWindow() {
        int n=131;
        int[] in=new int[n*n],out=new int[n*n];
        for(int y=0;y<n;y++) for(int x=0;x<n;x++) {
            int value=x<5||y<4?0:x<34?0xff0000:x<72||y>94?0xff00ff:
                    ((31*x+y)&255)<<16|((7*y+x)&255);
            in[y*n+x]=value;
        }
        for(int r:new int[]{1,2,5,13,24,40,127}) for(boolean vertical:new boolean[]{false,true}) {
            int step=vertical?n:1,line=vertical?1:n;
            AtlasPress.sweep(in,out,n,r,step,line);
            for(int j=0;j<n;j++) for(int i=0;i<n;i++) {
                int a=0,b=0;
                for(int k=-r;k<=r;k++) {
                    int sample=in[j*line+Math.clamp(i+k,0,n-1)*step];
                    a+=sample>>>16;
                    b+=sample&65535;
                }
                int width=2*r+1;
                assertEquals(((a+r)/width<<16)|(b+r)/width,out[j*line+i*step]);
            }
        }
    }
}
