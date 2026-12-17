package org.realisticworldgen.client;

import java.util.List;

/** Client view of the distant storm cues: drawn from the live atmosphere cells only; never evaluates storm physics. */
final class DistantStormView {
    /** Cues from the live cells, one list per tick, shared by every reader of that tick. */
    private static final SameTickStormCueCache<List<DistantStormLayout.Cue>> LIVE_CUES=new SameTickStormCueCache<>();
    private static final SameTickStormCueCache<List<DistantStormLayout.Cue>> LIVE_SHADOW_CUES=new SameTickStormCueCache<>();
    private DistantStormView() {}
    private static List<DistantStormLayout.Cue> live(SameTickStormCueCache<List<DistantStormLayout.Cue>> cache,Air.State air,double near) {
        var now=AtmosphereView.player();
        return cache.get(air.level,now.generation(),air.time,now.gameTime(),air.x,air.z,
            ()->now.ready()?AtmosphereFacade.cues(now.cells(),air.x,air.z,near,DistantStormView::coldAt):List.of());
    }
    /** Cold where the live sample at the cell's surface is at or below freezing: the cell's precipitation falls as snow. */
    private static boolean coldAt(double x,double z,double surfaceY) {
        var out=new org.realisticworldgen.planet.atmosphere.WeatherSample();
        AtmosphereView.sampleAt(x,surfaceY+2,z,surfaceY,0,out);
        return out.surfaceC<=0;
    }
    static List<DistantStormLayout.Cue> cues(Air.State air) {
        return live(LIVE_CUES,air,AtmosphereFacade.CUE_NEAR_BLOCKS);
    }
    static List<DistantStormLayout.Cue> shadowCues(Air.State air) {
        return live(LIVE_SHADOW_CUES,air,0);
    }
    /** The live view's generation, so a jump, a new source or a forget restarts every cue's track. */
    static long trackEpoch(Air.State air){return AtmosphereView.generation()+(1L<<40);}
    static void forget(){LIVE_CUES.clear();LIVE_SHADOW_CUES.clear();}
}
