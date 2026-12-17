package org.realisticworldgen.client;

/** Pure camera-level composition for sea fog and low ground mist. Both describe condensed water obscuring the same
 * view, so each proposes a pull from the same incoming native fog and the denser proposal wins; they are not applied
 * serially. This is optical composition only and owns no humidity state. */
final class FogLayerComposite {
    record Distances(float start,float end,float strength,float bankShare) {}
    private FogLayerComposite() {}
    static Distances compose(float start,float end,double bank,double mist,float mistStart,float mistEnd) {
        if(!finite(start,end,bank,mist,mistStart,mistEnd)||bank<0||bank>1||mist<0||mist>1)
            throw new IllegalArgumentException("invalid fog layers");
        float bs=lerp(start,AirSky.BANK_START,(float)bank),be=lerp(end,AirSky.BANK_END,(float)bank);
        float ms=lerp(start,mistStart,(float)mist),me=lerp(end,mistEnd,(float)mist);
        float bankReduction=Math.max(0,end-be),mistReduction=Math.max(0,end-me),sum=bankReduction+mistReduction;
        float bankShare=sum>1e-6F?bankReduction/sum:(bank>=mist?1:0);
        return new Distances(Math.min(start,Math.min(bs,ms)),Math.min(end,Math.min(be,me)),
                (float)Math.max(bank,mist),bankShare);
    }
    private static float lerp(float a,float b,float t){return a+(b-a)*t;}
    private static boolean finite(double... values){for(double v:values)if(!Double.isFinite(v))return false;return true;}
}
