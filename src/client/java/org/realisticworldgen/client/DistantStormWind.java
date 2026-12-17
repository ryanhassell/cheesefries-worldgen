package org.realisticworldgen.client;

/** Pure shortest-arc handoff for distant-cloud orientation across local wind changes. */
final class DistantStormWind {
    static final double MAX_TURN=.08;
    record Direction(double x,double z) {}
    private DistantStormWind() {}
    static Direction step(Direction previous,double windX,double windZ) {
        double length=Math.hypot(windX,windZ);
        if(length<1e-9)return previous==null?new Direction(1,0):previous;
        double target=Math.atan2(windZ,windX);if(previous==null)return new Direction(Math.cos(target),Math.sin(target));
        double at=Math.atan2(previous.z,previous.x),delta=target-at;
        while(delta>Math.PI)delta-=2*Math.PI;while(delta< -Math.PI)delta+=2*Math.PI;
        double next=at+Math.clamp(delta,-MAX_TURN,MAX_TURN);return new Direction(Math.cos(next),Math.sin(next));
    }
}
