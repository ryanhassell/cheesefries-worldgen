package org.realisticworldgen.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.biome.Biome;
import org.realisticworldgen.fabric.LocalWeatherPackets;

/** Short-lived client view of the server's sampled local cell; it never evaluates or owns weather physics. */
public final class LocalWeatherView {
    /** Fresh server-authoritative downwind vector in client blocks per tick. */
    record Wind(double x,double z) {}
    /** Exact persisted surface/root-zone observation for the sampled model cell. Millimetres are equivalent water depth. */
    public record SurfaceWetness(String sourceId,long cell,long endSecond,float storageMm,float capacityMm,
                                 float soilWaterMm,float soilCapacityMm) {
        public SurfaceWetness(String sourceId,long cell,long endSecond,float storageMm,float capacityMm) {
            this(sourceId,cell,endSecond,storageMm,capacityMm,0,0);
        }
        public float fraction(){return Math.clamp(storageMm/capacityMm,0,1);}
        public float rootFraction(){return soilCapacityMm>0?Math.clamp(soilWaterMm/soilCapacityMm,0,1):0;}
    }
    private static final long EXPIRE_TICKS=LocalWeatherPackets.SEND_TICKS*3L;
    /** A held sample keeps its fields (latitude, wetness, soil, regional moisture) this long without a new packet (about two minutes),
     *  so a stall or a clock resync does not blank them. */
    static final long HOLD_TICKS=2_400L;
    /** An arrival in the same world within this window is late: it cannot roll the view back to an older weather tick. */
    private static final long LATE_TICKS=EXPIRE_TICKS;
    /** The client clock steps backwards when a time sync lands behind its own tick count (the server stalled while the
     *  client kept ticking). A step back up to this many ticks keeps the held sample current, and the sample's anchors
     *  move back with the clock. */
    static final long CLOCK_SLACK_TICKS=400L;
    /** Whether {@code now} is inside {@code window} ticks of {@code anchor}. A clock that stepped back, within the slack,
     *  still counts as inside; one that stepped forward is judged by the window alone. */
    static boolean withinWindow(long anchor,long now,long window) {
        return now>=anchor?now-anchor<=window:anchor-now<=CLOCK_SLACK_TICKS;
    }
    // The two point samples describe one player site, even when a respawn reuses
    // the level and entity id. Regional atmosphere windows have their own lifetime.
    private static java.lang.ref.WeakReference<Object> observer;
    static void observePlayer(Object player) {
        if(observer!=null&&observer.refersTo(player))return;
        forget();
        observer=new java.lang.ref.WeakReference<>(player);
    }

    private static LocalWeatherPackets.State state;
    private static long receivedAt;
    /** The game time last observed on the held sample's clock, so a backward step can be measured. */
    private static long seenAt;
    private static ClientLevel sourceLevel;
    /** The dimension of {@link #sourceLevel}, fixed for that level, so the per-call checks never rebuild the string. */
    private static String sourceDimension;
    private static org.realisticworldgen.fabric.WeatherEventPackets.State eventState;
    private static long eventReceivedAt;
    /** The game time last observed on the event's clock, so a backward step moves its receive time back with it. */
    private static long eventSeenAt;
    private static ClientLevel eventLevel;
    private LocalWeatherView() {}

    static void receiveEvent(org.realisticworldgen.fabric.WeatherEventPackets.State packet,ClientLevel level) {
        if(!packet.dimension().equals(level.dimension().identifier().toString()))return;
        long now=level.getGameTime();keepClock(level,now);
        if(eventLevel==level&&eventState!=null&&withinWindow(eventReceivedAt,now,EXPIRE_TICKS)
                &&packet.weatherTick()<eventState.weatherTick())return;
        eventState=packet;eventReceivedAt=now;eventSeenAt=now;eventLevel=level;
    }
    /** The regional event this client level holds, from its own {@code weather_event_v1} packet alone: the packet's dimension and
     *  its receive time decide, with no pairing to any other packet. Null when none is held or it has expired. */
    public static org.realisticworldgen.planet.WeatherEventState events(ClientLevel level) {
        if(level==null)return null;
        long now=level.getGameTime();keepClock(level,now);
        return eventLevel==level?freshEvent(eventState,eventReceivedAt,level.dimension().identifier().toString(),now):null;
    }
    public static boolean isCommandedEvent(ClientLevel level) {return events(level)!=null&&eventState.commanded();}
    /** The event of {@code packet} when it is for {@code dimension} and was received no more than {@link #EXPIRE_TICKS} before
     *  {@code now}; null otherwise. The event's own freshness only: nothing else has to be fresh beside it. */
    static org.realisticworldgen.planet.WeatherEventState freshEvent(org.realisticworldgen.fabric.WeatherEventPackets.State packet,
                                                                      long eventReceived,String dimension,long now) {
        return packet!=null&&dimension!=null&&packet.dimension().equals(dimension)
                &&now>=eventReceived&&now-eventReceived<=EXPIRE_TICKS?packet.event():null;
    }
    /** Whether the {@code surface_climate_v1} packet behind the latitude, moisture, wetness and soil getters is held for this
     *  dimension and has not run out. That packet's own receive time and dimension, never the sky's authority and never an event's. */
    static boolean fieldsFresh(LocalWeatherPackets.State packet,long packetReceived,String dimension,long now) {
        return packet!=null&&dimension!=null&&packet.dimension().equals(dimension)&&withinWindow(packetReceived,now,HOLD_TICKS);
    }
    private static boolean fieldsFresh(ClientLevel level) {
        if(level==null)return false;
        long now=level.getGameTime();keepClock(level,now);
        return sourceLevel==level&&fieldsFresh(state,receivedAt,sourceDimension,now);
    }

    /** Moves the held anchors back with a clock that stepped backwards since it was last observed. A step forward needs
     *  nothing: the window simply ages. Only the held sample's own level is ever shifted. */
    private static void keepClock(ClientLevel level,long now) {
        if(eventLevel==level&&eventState!=null) {
            long eventStep=now-eventSeenAt;
            eventSeenAt=now;
            if(eventStep<0)eventReceivedAt+=eventStep;
        }
        if(sourceLevel!=level||state==null)return;
        long step=now-seenAt;
        seenAt=now;
        if(step>=0)return;
        receivedAt+=step;
    }

    static void receive(LocalWeatherPackets.State packet,ClientLevel level) {
        String dimension=level.dimension().identifier().toString();long now=level.getGameTime();
        if(!packet.dimension().equals(dimension))return;
        keepClock(level,now);
        boolean sameWorld=sourceLevel==level;
        // A late packet must not roll the local view back inside one world. A new level, an expired sample, or a weather
        // tick that went backwards after the late window resets the anchor: those values replace the old.
        if(lateArrival(state,receivedAt,sameWorld,packet.weatherTick(),now))return;
        state=packet;receivedAt=now;seenAt=now;sourceLevel=level;sourceDimension=dimension;
    }
    /** A packet from the same world, inside the late window, whose weather tick is older than the one already held. */
    static boolean lateArrival(LocalWeatherPackets.State current,long heldAt,boolean sameWorld,long packetTick,long now) {
        return sameWorld&&current!=null&&withinWindow(heldAt,now,LATE_TICKS)&&packetTick<current.weatherTick();
    }
    /** True on a planet level, where the live atmosphere owns the sky from the first tick (calm until a frame is held),
     *  never vanilla. A non-planet dimension keeps vanilla weather. */
    public static boolean hasAuthoritativeSample(ClientLevel level) {
        return AtmosphereFacade.active(level);
    }
    /** Rain-column intensity: the atmosphere's on a planet level, vanilla's own elsewhere. Snow has its own wind-driven visual. */
    public static float rainIntensity(ClientLevel level,float vanilla) {
        return AtmosphereFacade.active(level)?AtmosphereFacade.rain(AtmosphereView.player()):vanilla;
    }
    /** Sky and fog rain for vanilla's weather attributes: the atmosphere's on a planet level, vanilla's elsewhere. */
    public static float skyRain(ClientLevel level,float vanilla) {
        return AtmosphereFacade.active(level)?AtmosphereFacade.skyRain(AtmosphereView.player()):vanilla;
    }
    /** Sky thunder for vanilla's weather attributes: the atmosphere's on a planet level, vanilla's elsewhere. */
    public static float skyThunder(ClientLevel level,float vanilla) {
        return AtmosphereFacade.active(level)?AtmosphereFacade.thunder(AtmosphereView.player()):vanilla;
    }
    /** True only while {@link #vanillaRainLevel} is reading vanilla's own value, so the sky override stands aside. */
    private static boolean readingVanilla;
    public static boolean readingVanilla() {return readingVanilla;}
    /** Vanilla's own rain level, for the client's raw global value. */
    public static float vanillaRainLevel(ClientLevel level) {
        readingVanilla=true;
        try {return level.getRainLevel(1);}
        finally {readingVanilla=false;}
    }
    /** The atmosphere's precipitation type on a planet level, which can cross a biome whose annual climate disables vanilla's. */
    public static Biome.Precipitation precipitationAt(ClientLevel level,Biome.Precipitation vanilla) {
        return AtmosphereFacade.active(level)?AtmosphereFacade.precipitation(AtmosphereView.player()):vanilla;
    }
    /** Whether the global vanilla precipitation renderer stands aside: on a planet level, while the atmosphere says so. */
    public static boolean suppressesVanillaPrecipitation(ClientLevel level) {
        return AtmosphereFacade.active(level)&&AtmosphereFacade.suppressesVanilla(AtmosphereView.player());
    }
    static boolean applyAtmosphere(Air.State air) {
        if(!AtmosphereFacade.active(air.level))return false;
        AtmosphereFacade.apply(air,AtmosphereView.player());return true;
    }
    /** The atmosphere's wind with the client's own gust envelope put back for visuals and audio. The server's force path
     *  reads the packet and never this. A non-planet level has no local wind here. */
    static void applyWind(Air.State air) {
        if(AtmosphereFacade.active(air.level))AtmosphereFacade.applyWind(air,AtmosphereView.player(),AtmosphereFacade.liveGust(air));
    }
    /** The atmosphere's wind on a planet level; null elsewhere. */
    static Wind wind(ClientLevel level) {
        if(!AtmosphereFacade.active(level))return null;
        var w=AtmosphereFacade.wind(AtmosphereView.player());return new Wind(w[0],w[1]);
    }
    /** Server model latitude, including wrapped and cube planets that have no readable world-border latitude. */
    public static double latitude(ClientLevel level) {
        return fieldsFresh(level)?state.latitude():Double.NaN;
    }
    /** Present only while the matching server weather packet is fresh and carries a persisted loaded-cell observation. */
    public static SurfaceWetness surfaceWetness(ClientLevel level) {
        if(!fieldsFresh(level)||state.wetnessSource().isEmpty())return null;
        return new SurfaceWetness(state.wetnessSource(),state.wetnessCell(),state.wetnessEndSecond(),
            state.wetnessMm(),state.wetnessCapacityMm(),state.soilWaterMm(),state.soilCapacityMm());
    }
    /** Bounded model regional-moisture proxy; this is neither measured humidity nor shallow stored water. */
    public static float regionalMoisture(ClientLevel level){return fieldsFresh(level)?state.regionalMoisture():-1;}
    // Either packet may have reached the new level before its first atmosphere window.
    static void retainLevel(Object level) {
        if(level==null||sourceLevel!=level) {
            state=null;receivedAt=0;seenAt=0;sourceLevel=null;sourceDimension=null;
        }
        if(level==null||eventLevel!=level) {
            eventState=null;eventReceivedAt=0;eventSeenAt=0;eventLevel=null;
        }
    }
    static void forget(){observer=null;retainLevel(null);}
}
