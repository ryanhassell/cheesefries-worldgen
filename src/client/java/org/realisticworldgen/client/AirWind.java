package org.realisticworldgen.client;

import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.Year;

/** The sun, the wind and the year, as the client can read them where the player stands.
 *
 *  THE SUN comes from the game itself. Minecraft 26.2 drives its sky from an environment attribute on a timeline, so
 *  {@code minecraft:visual/sun_angle} is the very number the sky renderer turns the sun by -- degrees, zero at noon,
 *  running once round the clock -- and reading it means a shaft of daylight and a rainbow stand against the sun that is
 *  actually drawn in the sky, at any hour, in any dimension, under any datapack that retimes the day. The vector follows
 *  the sky renderer's own two rotations: a turn about X by that angle and a quarter turn about Y, which put the sun
 *  overhead at noon and on the +X horizon at dawn, because east is +X.
 *
 *  THE WIND is the planet's own. {@link org.realisticworldgen.planet.OceanCirculation} builds the world's weather on a
 *  three-cell zonal wind -- easterly trades at the equator, westerlies in the midlatitudes, easterlies at the poles,
 *  {@code -cos(3*PI*latitude)} -- and the air a player stands in must be the same wind that drove the currents that set
 *  the climate that grew the biome round them, or a dust devil would lean one way and the world would have been built
 *  another. The client has no planet model, so latitude is read from the one piece of the planet's geometry the server
 *  already sends every client for its own reasons: the world border, which {@code RealisticWorldgen} sets to the planet's
 *  side in blocks. On a bounded planet a column's latitude is {@code 2*z/side}, exactly what the model's grid uses, so
 *  the trade winds here sit under the trade winds there. The current local-weather packet now supplies model latitude
 *  directly, including on wrapped and cube planets; border geometry is only the fallback before or after a fresh packet.
 *
 *  Over that steady band sit the two things that make wind look like wind: a SWING, the whole field veering over about
 *  ten minutes, and a GUST, its strength breathing over about twenty seconds, both from the same value noise the planet
 *  is built from so they are smooth and repeatable rather than random per tick. Rain stiffens it and a thunderstorm
 *  doubles it, which is what makes R367's rain curtain lean and R371's wisps go out -- and a storm that is still on its
 *  way stiffens it BEFORE either, which is R367's gust front and is the one warning that arrives ahead of the weather.
 *
 *  THE YEAR is derived from the shared day clock. The local view shifts by half a year south of the equator, so leaves,
 *  pollen and migrating birds follow their hemisphere while the server's temperature and snow use the same year.
 *
 *  The count itself now lives in {@link Year}, in code both sides compile against, because R310's salmon run and R304's
 *  denning bear are SERVER behaviour that answers the same date. Two copies of the calendar would have meant a bear
 *  denning on one and the leaves turning on another, which is a visible lie; everything below delegates. */
public final class AirWind {
    private AirWind() {}
    /** Game days in a year, from the shared clock: eight days a season. */
    public static final int YEAR=Year.DAYS;
    /** Wind speed in blocks a tick at its steadiest, and the most a thunderstorm can raise it to. */
    public static final double CALM=.012,STORM=.075;

    /** The unit vector toward the sun, written into the state. */
    static void sun(Air.State state) {
        float degrees;
        try {
            degrees=state.level.environmentAttributes().getValue(EnvironmentAttributes.SUN_ANGLE,new Vec3(state.x,state.y,state.z));
        } catch(RuntimeException e) {
            // A dimension with no sun track at all: treat it as permanent noon rather than throwing every tick.
            degrees=0;
        }
        double a=Math.toRadians(degrees);
        state.sunX=-Math.sin(a);state.sunY=Math.cos(a);state.sunZ=0;
        state.sunUp=state.sunY>0;
    }

    /** The breathing gust envelope at a point and time: about 0.55 to 1.3, never a dead calm. Shared with the local
     *  weather view, which puts it back on the server's sustained wind for visuals and audio. */
    static double gust(double x,double z,double t) {return .55+.75*Noise.value(9019,x/512,t/400.0,z/512);}

    /** The wind where the player stands, written into the state. Called once a second with the rest of the survey. */
    static void wind(Air.State state) {
        double lat=latitude(state);
        double x=state.x,z=state.z,t=state.time;
        // The planet's own three-cell band, and the wobble that keeps it from being perfectly zonal -- the same shape
        // OceanCirculation gives it, at the same sign, so the trades here blow the way the currents there were driven.
        double zonal=-Math.cos(3*Math.PI*lat)+.30*Noise.value(9001,x/4096,0,z/4096);
        double meridional=.22*Noise.value(9007,x/3072,0,z/3072);
        // The swing: the whole field veering over about ten minutes, so a player who watches for a while sees the wind
        // come round rather than sit in one quarter forever.
        double swing=.6*Noise.value(9013,x/2048,t/12000.0,z/2048);
        double dirX=zonal+swing*meridional,dirZ=meridional-swing*zonal;
        double length=Math.hypot(dirX,dirZ);
        if(length<1e-6) {dirX=1;dirZ=0;length=1;}
        // The gust: strength breathing over about twenty seconds, never falling to a dead calm.
        double gust=gust(x,z,t);
        // R367. THE GUST FRONT, which is the first thing a storm sends and the only warning that arrives before the
        // rain. The outflow under a storm spreads out along the ground ahead of it, so the trees start moving while
        // the sky overhead is still clear, and a multiplier keyed to the rain LEVEL alone can never say that: it rises
        // with the rain, which is to say it arrives with it. AirStorm.gust is keyed to the FRONT instead -- full from
        // the moment the rain level starts climbing, which is the same moment the curtain appears on the horizon a
        // hundred and fifty blocks upwind -- so the wind stiffens first, and the rain comes afterwards.
        double weather=1+1.6*state.rain+2.4*state.thunder+AirStorm.gust(state.front);
        state.wind=Math.min(STORM,CALM*Math.max(.35,gust)*weather*(.7+.6*Math.min(1.4,length)));
        state.windX=dirX/length*state.wind;state.windZ=dirZ/length*state.wind;
    }

    /** The planet's latitude at the player, -1 to 1, or 0 where the client cannot know it. On a bounded planet the server
     *  has already told every client the planet's side by setting the world border to it, and the model's own grid puts a
     *  column's latitude at {@code 2*z/side}. A default-sized border is vanilla's 60-million-block one and means this is
     *  not a bounded planet at all. */
    public static double latitude(Air.State state) {
        double fromServer=LocalWeatherView.latitude(state.level);
        return Double.isFinite(fromServer)?fromServer:latitude(state.level,state.z);
    }
    public static double latitude(net.minecraft.client.multiplayer.ClientLevel level,double z) {
        double side=level.getWorldBorder().getSize();
        if(!(side>=4096&&side<=1_048_576)) return 0;
        return Noise.clamp(2*z/side,-1,1);
    }

    /** R379. The wind the SEA answers to, at a point: {@code {dirX, dirZ, metres a second}}, the direction it blows
     *  toward.
     *
     *  The same planet's wind as {@link #wind} -- the three-cell band at this latitude, its wobble and its ten-minute
     *  swing, stiffened by rain and doubled in a thunderstorm -- WITHOUT the twenty-second gust: a sea is raised over
     *  hours and does not rise and fall with every gust over it. In its place, the difference between one day and the
     *  next, over about two days, so some clear days are glassy and some are breezy. The speed is put on the scale the
     *  sea is written in: {@link #CALM} on a steady band is a gentle breeze of about four metres a second, and
     *  {@link #STORM} is a gale of twenty-four. Every client computes the same number for the same place and moment. */
    public static double[] sea(net.minecraft.client.multiplayer.ClientLevel level,double x,double z,long time,
                               float rain,float thunder) {
        double lat=latitude(level,z);
        double zonal=-Math.cos(3*Math.PI*lat)+.30*Noise.value(9001,x/4096,0,z/4096);
        double meridional=.22*Noise.value(9007,x/3072,0,z/3072);
        double swing=.6*Noise.value(9013,x/2048,time/12000.0,z/2048);
        double dirX=zonal+swing*meridional,dirZ=meridional-swing*zonal;
        double length=Math.hypot(dirX,dirZ);
        if(length<1e-6) {dirX=1;dirZ=0;length=1;}
        double day=.6+.8*(.5+.5*Noise.value(9023,x/8192,time/40000.0,z/8192));
        double weather=1+1.6*rain+2.4*thunder;
        double speed=Math.min(STORM,CALM*day*weather*(.7+.6*Math.min(1.4,length)));
        return new double[]{dirX/length,dirZ/length,speed/STORM*24};
    }
    /** R379. The ocean's swell at a point: {@code {dirX, dirZ, significant height in blocks}}. Swell is raised by
     *  weather somewhere else and arrives whatever the wind here is doing, so it follows the planet's band -- it runs
     *  with the westerlies and the trades -- and a slow state of the ocean over two or three days, and grows when the
     *  world's weather turns to rain and storm. Which way it actually arrives at a coast is the coast's business:
     *  {@link org.realisticworldgen.surf.SurfField} bends it toward the open water the coast can see. */
    public static double[] swell(net.minecraft.client.multiplayer.ClientLevel level,double x,double z,long time,
                                 float rain,float thunder) {
        double lat=latitude(level,z);
        double zonal=-Math.cos(3*Math.PI*lat),meridional=.35*Noise.value(9031,x/8192,0,z/8192);
        double length=Math.hypot(zonal,meridional);
        if(length<1e-6) {zonal=1;meridional=0;length=1;}
        double state=.5+.5*Noise.value(9029,x/16384,time/60000.0,z/16384);
        return new double[]{zonal/length,meridional/length,.3+1.1*state+.35*rain+.45*thunder};
    }

    /** Where the year stands, 0 to 1 from the turn of spring. {@code seasonTick} is the calendar's tick
     *  ({@code Seasons.tick(level)}, which on the client is the extrapolated {@code season_clock_v1}), not the day clock. */
    public static float season(long seasonTick) {return Year.phase(seasonTick);}
    /** Local phenology is opposite across the equator, including when the world is resumed from a save. */
    public static float localSeason(long seasonTick,double latitude) {
        return (float)((Year.phase(seasonTick)+(latitude<0?.5:0))%1);
    }
    /** How far into a given season the year is, 1 at its middle and 0 outside it, overlapping its neighbours so nothing
     *  in the air switches on at a date. {@code centre} is that season's phase: spring .125, summer .375, autumn .625,
     *  winter .875. */
    public static float weight(float season,double centre) {return Year.weight(season,centre);}
    public static float spring(float season) {return Year.spring(season);}
    public static float summer(float season) {return Year.summer(season);}
    public static float autumn(float season) {return Year.autumn(season);}
    public static float winter(float season) {return Year.winter(season);}
}
