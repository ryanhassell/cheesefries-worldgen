package org.realisticworldgen.client;

import java.lang.ref.WeakReference;

import org.realisticworldgen.fabric.AtmosphereMapPackets;
import org.realisticworldgen.planet.PlanetConfig;

/** Pure map-storm packet lifecycle; it owns no terrain raster or atlas request state. */
final class PlanetMapCloudOverlayPolicy {
    /** The open map asks again this many game ticks after its last request, view changed or not. */
    static final long REGULAR_REQUEST_TICKS=100;
    static final long SERVER_RATE_LIMIT_TICKS=AtmosphereMapPackets.REQUEST_GAP_TICKS;
    /** Drawn positions never extrapolate further than this past a packet, in seconds (a stale packet does not run away). */
    static final double MAX_EXTRAPOLATION_SECONDS=60;
    private PlanetMapCloudOverlayPolicy() {}
    static boolean accept(boolean closed,String dimension,int acceptedToken,int requestedToken,long acceptedWeather,
                          AtmosphereMapPackets.State packet) {
        return !closed&&packet!=null&&dimension!=null&&dimension.equals(packet.dimension())
                &&packet.token()>acceptedToken&&packet.token()<=requestedToken&&packet.weatherTick()>=acceptedWeather;
    }
    // A settings detour reuses the screen. Never reopen the range of tokens it just closed.
    static final class Replies {
        private int issued,accepted;
        private String dimension;

        Replies(int seed) {issued=accepted=seed;}
        boolean pending() {return issued!=accepted;}
        int next() {return ++issued;}
        void retire() {accepted=issued;}

        boolean enter(String level) {
            if(java.util.Objects.equals(level,dimension)) return false;
            dimension=level;
            retire();
            return true;
        }

        boolean take(boolean closed,String level,AtmosphereMapPackets.State latest,AtmosphereMapPackets.State packet) {
            if(dimension==null||!dimension.equals(level)||!accept(closed,level,accepted,issued,
                    latest==null?Long.MIN_VALUE:latest.weatherTick(),packet)) return false;
            accepted=packet.token();
            return true;
        }
    }

    static boolean overlaps(double centerX,double centerZ,double span,AtmosphereMapPackets.State packet) {
        // Zoom does not change the world footprint. Keep drawing the part actually sampled.
        // A delayed response remains valid where its world coordinates overlap, but disappears after a pan entirely
        // leaves its sampled square instead of looking like a cloud field attached to the screen.
        double reach=(packet.span()+span)*.5;
        return Math.abs(centerX-packet.centerX())<reach&&Math.abs(centerZ-packet.centerZ())<reach;
    }
    /** Packet coordinates covering the view. A whole cube uses the atlas cross-net's four-face width. */
    static Frame frame(boolean whole,int topology,int side,double centerX,double centerZ,double span) {
        if(whole) return topology==PlanetConfig.Topology.CUBE.ordinal()
                ?new Frame(side/2,0,4*side):new Frame(0,0,side);
        int width=Math.clamp((int)Math.ceil(span),64,side);
        if(topology==PlanetConfig.Topology.BOUNDED.ordinal()
                &&side-width<=Math.ceilDiv(side,AtmosphereMapPackets.MIN_GRID)+2) {
            // Near full width even half a radar cell of snapping can consume all
            // the server's padding. Reserve a block per edge for the floored centre
            // or a fractional strip can keep the entire old globe forecast selected.
            width+=2;
            if(width>=side) return new Frame(0,0,side);
        }
        return new Frame((int)Math.floor(centerX),(int)Math.floor(centerZ),width);
    }
    /** Changed views send at the first server-safe tick; unchanged views retry every {@link #REGULAR_REQUEST_TICKS} ticks. */
    static boolean requestDue(long nowTick,long lastRequestTick,boolean viewChanged) {
        if(lastRequestTick==Long.MIN_VALUE||nowTick<lastRequestTick)return true;
        long since=nowTick-lastRequestTick;
        return since>=SERVER_RATE_LIMIT_TICKS&&(viewChanged||since>=REGULAR_REQUEST_TICKS);
    }
    // The server cooldown belongs to the player, not the screen. Remember
    // just the last send on this connection, never a world or a forecast.
    static final class RequestGate {
        private WeakReference<Object> connection=new WeakReference<>(null);
        private long lastTick=Long.MIN_VALUE;
        private boolean retry;

        boolean due(Object session,long tick,boolean changed,boolean pending) {
            if(session==null||tick==Long.MIN_VALUE) return false;
            return !connection.refersTo(session)||requestDue(tick,lastTick,changed||(retry&&pending));
        }

        void sent(Object session,long tick,boolean changed) {
            if(!connection.refersTo(session)) connection=new WeakReference<>(session);
            lastTick=tick;
            // Jitter can compress a pair of sends into one server cooldown.
            // Retry an unanswered view change once, then resume the normal cadence.
            retry=changed;
        }
    }

    /** A storm or system position {@code ageTicks} after the packet's frame plus {@code sinceReceiptSeconds} of wall time. */
    static double drift(double position,double velocityMetresPerSecond,int ageTicks,double sinceReceiptSeconds) {
        double seconds=Math.clamp(ageTicks/20.0+Math.max(0,sinceReceiptSeconds),0,MAX_EXTRAPOLATION_SECONDS);
        return position+velocityMetresPerSecond*seconds;
    }
    record Frame(int centerX,int centerZ,int span) {
        boolean contains(double x,double z) {
            double half=span/2.;return x>=centerX-half&&x<centerX+half&&z>=centerZ-half&&z<centerZ+half;
        }
    }
}
