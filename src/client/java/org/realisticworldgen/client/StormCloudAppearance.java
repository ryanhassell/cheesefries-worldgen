package org.realisticworldgen.client;

/** Pure compact appearance channel carried through a particle's otherwise-unused vertical-speed argument. */
final class StormCloudAppearance {
    private static final int LEVELS=4095,BASE=4096;
    private StormCloudAppearance() {}
    static double encode(double height,int depthLayer,double strength){long h=Math.round(Math.clamp(height,0,1)*LEVELS),s=Math.round(Math.clamp(strength,0,1)*LEVELS);return Math.clamp(depthLayer,0,2)*(double)BASE*BASE+s*(double)BASE+h;}
    static double height(double encoded){return (Math.round(encoded)%BASE)/(double)LEVELS;}
    static double strength(double encoded){return (Math.round(encoded)/BASE%BASE)/(double)LEVELS;}
    static int depthLayer(double encoded){return Math.clamp((int)(Math.round(encoded)/(long)(BASE*BASE)),0,2);}
    static int depthLayer(double relativeDistance,double depthRadius){
        double normalized=Math.clamp(relativeDistance/Math.max(1,depthRadius),-1,1);
        return normalized<-.22?2:normalized>.22?0:1;
    }
    static float shade(double height,int layer,double strength){double h=Math.clamp(height,0,1),s=Math.clamp(strength,0,1);return (float)Math.clamp(.31+.43*Math.pow(h,.62)+.055*layer+s*(.10*h-.14*(1-h)),0,1);}
    static float alpha(double height,int layer,double strength){return (float)Math.clamp(.24+.065*layer+.05*Math.clamp(height,0,1)+.045*Math.clamp(strength,0,1),0,1);}
    static float size(double height,int layer,double strength,double variation){
        double h=Math.clamp(height,0,1),s=Math.clamp(strength,0,1),v=Math.clamp(variation,0,1);
        double tower=Math.sin(Math.PI*Math.clamp((h-.08)/.68,0,1));
        double upper=Math.clamp((h-.70)/.30,0,1),anvil=upper*upper*(3-2*upper)*s;
        // Profile-scale overlap makes the middle tower and anvil read as connected volume. Restrained variation leaves
        // stepped gaps at the edge without turning the body back into unrelated puffs.
        return (float)(6.8+.65*Math.clamp(layer,0,2)+2.35*tower+2.65*anvil+1.8*v);
    }
}
