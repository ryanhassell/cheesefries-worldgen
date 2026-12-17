package org.realisticworldgen.client.wind;

import org.realisticworldgen.planet.Noise;

/** Every number of the wind wisps lives here, so the look can be tuned in one place. Wind is in blocks per tick. */
public final class WispTuning {
    private WispTuning() {}

    /** Lifetime in ticks: 110 to 170 (5.5 to 8.5 seconds). */
    public static final int MIN_LIFE=110,LIFE_SPREAD=61,MEAN_LIFE=140;
    /** How many ticks of head history are drawn, and the fade in and out of a whole wisp. */
    public static final int TRAIL_TICKS=44,FADE_IN=12,FADE_OUT=30;
    /** Head positions kept per tick, so a loop of 6 ticks is still drawn round. */
    public static final int SUBSAMPLES=4;

    /** Strip look: half width in blocks (0.0175 gives a 0.035 wide line), widening with distance so far wisps stay legible. */
    public static final double MIN_HALF_WIDTH=.0175,HALF_WIDTH_PER_BLOCK=.0008;
    /** Polyline vertices are snapped to this grid (one pixel of a 16 pixel block). */
    public static final double GRID=1.0/16;
    /** Head opacity, and the exponent that makes the tail fade out long and slow. */
    public static final double HEAD_ALPHA=.9,TAIL_EXPONENT=1.3;

    /** Target live wisps by wind speed. Below the first knot the curve is linear from 0.3 at 0.004 up to 1 at 0.006. */
    public static final double[] KNOT_SPEED={.006,.012,.03,.05,.08,.10};
    public static final double[] KNOT_COUNT={1,2,5,9,15,22};
    public static final double TINY_SPEED=.004,TINY_COUNT=.3;
    public static final int MAX_LIVE=28,MAX_SPAWN_PER_TICK=2;
    /** Ticks over which a shortfall against the target is made up, on top of replacing the wisps that die. */
    public static final double REFILL_TICKS=60;
    /** Particles setting scale on the target: ALL, DECREASED, MINIMAL. */
    public static final double SCALE_ALL=1,SCALE_DECREASED=.5,SCALE_MINIMAL=.15;
    /** Gust band that modulates the spawn rate (the gust envelope is about 0.925 on average). */
    public static final double GUST_MEAN=.925,GUST_LOW=.65,GUST_HIGH=1.35;
    /** Rain, snow and fog cut the rate by at most this much, so storm wind still shows wisps. */
    public static final double WEATHER_MAX_CUT=.30;
    /** Canopy shelter: rate and speed multipliers. */
    public static final double SHELTER_RATE=.25,SHELTER_SPEED=.40;

    /** Spawn volume: horizontal distance from the camera, height above the eye, and the distance a wisp is dropped at. */
    public static final double NEAR=3,FAR=26,MAX_ABOVE=7,DESPAWN=40,DESPAWN_FADE=10;
    /** Share of spawns put in the view cone, the cone half angle, and the chance a downwind spawn is flipped upwind. */
    public static final double CONE_SHARE=.7,CONE_HALF_ANGLE=Math.toRadians(55),UPWIND_FLIP=.45;

    /** VISUAL SPEED. A head advects at (SPEED_BASE + SPEED_GAIN * v) blocks per second, v being the real wind in blocks per
     *  tick (so 15 m/s, v 0.05, crosses 9.5 blocks per second, not 1). The base fades out below TINY_SPEED so dead calm stays still. */
    public static final double SPEED_BASE=2.5,SPEED_GAIN=140,TICKS_PER_SECOND=20;
    /** Trail length in blocks: TRAIL_BASE + TRAIL_GAIN * v, shown as the last WINDOW_MIN..TRAIL_TICKS ticks of the head. */
    public static final double TRAIL_BASE=3,TRAIL_GAIN=40;
    public static final int WINDOW_MIN=8;
    /** A head advances in sub-steps of at most this many blocks, so a one block wall or a thin pillar is never skipped. */
    public static final double SUBSTEP=.4;
    /** Upwind spawn reach grows from FAR to UPWIND_FAR as the wind goes from UPWIND_FROM to UPWIND_TO (blocks per tick). */
    public static final double UPWIND_FAR=30,UPWIND_FROM=.03,UPWIND_TO=.08;

    /** Wind field: noise correlation length in blocks, horizontal turbulence and lift as a share of the wind speed. */
    public static final double CORRELATION=6,TURBULENCE=.16,LIFT=.08,DRIFT_TIME=1500;

    /** Curls: radius in blocks, elongation of the loop along the travel, duration in ticks, and how much faster than the
     *  drift the head must swing at the peak of the turn. Each loop is one closed turn (360 degrees). */
    public static final double CURL_MIN_RADIUS=.25,CURL_MAX_RADIUS=.60,CURL_MIN_ELONGATION=1.0,CURL_ELONGATION_SPREAD=.6;
    public static final int CURL_MIN_TICKS=14,CURL_MAX_TICKS=30,MAX_CURLS=3,CURL_FIRST=20,CURL_LAST_GAP=36,CURL_GAP=2;
    public static final double CURL_SPEED_RATIO=1.5,CURL_PLANE_MIN=.3;
    /** The curl scales with the wind: at CURL_FAST_SPEED the radius is 0.5..1.0 blocks and the duration 6..12 ticks
     *  (the CURL_MIN/MAX values above hold at calm). The closing rule may widen a loop to CURL_RADIUS_LIMIT in a storm. */
    public static final double CURL_FAST_SPEED=.10,CURL_FAST_MIN_RADIUS=.5,CURL_FAST_MAX_RADIUS=1.0,CURL_RADIUS_LIMIT=1.6;
    public static final int CURL_FAST_MIN_TICKS=6,CURL_FAST_MAX_TICKS=12;
    /** Meander between curls: amplitude in blocks and the noise time scale in ticks. */
    public static final double MEANDER=.15,MEANDER_TICKS=20,MEANDER_LATERAL=.3;

    /** Terrain: a blocked head rises up to this many blocks, at this speed share and this climb rate (blocks per tick). */
    public static final double MAX_RISE=3,CLIMB_SPEED=.6,CLIMB_RATE=.35,CLEARANCE=.25;
    /** Ticks a wisp may spend under a roof before it fades out early. */
    public static final int ROOF_TICKS=8;

    /** A hash random number in [0,1), deterministic per (seed, tick, index, salt). No shared state. */
    public static double unit(long seed,long tick,int index,int salt) {
        return Noise.unit(Noise.mix(Noise.mix(Noise.mix(seed)+tick)+index*0x9e3779b97f4a7c15L)+salt);
    }
}
