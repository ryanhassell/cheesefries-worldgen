package org.realisticworldgen.client;

import org.realisticworldgen.planet.WeatherEventState;

/** The air effects run before the next camera render. Current snowfall takes precedence over
 *  stale sediment, and a local camera veto also covers a dry, frozen summit. */
final class DustTransition {
    private DustTransition() {}

    static boolean blocked(Air.State state,WeatherEventState event) {
        if(state.snow>0) return true;
        if(event!=null&&switch(event.kind()) {
            case SNOW,THUNDERSNOW,BLIZZARD,FREEZING_RAIN,HAIL -> true;
            default -> false;
        }) return true;
        // A distant wall also has zero fog. Only treat zero as a veto inside its geometric range.
        return SandLook.fogShare()==0&&DustWallLook.fogShare(SandLook.wallDistance)>0;
    }
}
