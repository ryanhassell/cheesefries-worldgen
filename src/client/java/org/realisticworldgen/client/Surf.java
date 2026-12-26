package org.realisticworldgen.client;

import net.minecraft.client.multiplayer.ClientLevel;
import org.realisticworldgen.surf.RapidSprayModel;
import org.realisticworldgen.surf.SurfFar;
import org.realisticworldgen.surf.SurfField;

import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;

public final class Surf {
    private Surf() {}
    /** Side of the coast field in blocks. It has to reach further than the coast is drawn from it, because refraction
     *  and exposure at the near edge are decided by water past it, and the shore that shelters a bay can be outside the
     *  frame. */
    public static final int SIZE=224;
    /** The lattice the fields' corners are held to, how far the camera may walk from the middle before they are
     *  rebuilt, and how long they stand. */
    static final int SNAP=16,DRIFT=32,STALE_MILLIS=8000;
    /** How long an old field and its replacement are drawn crossfaded, in seconds. */
    static final float FADE_SECONDS=1.6F;

    /** The coast and its spray emitters always share a measurement. Only a sheet request also needs the open
     *  sea and fluid corners. A coast-only build stays internal and is never handed out by sea() or fading(). */
    public record Sea(SurfField near,SurfFar far,long nanos,RapidSprayModel.Plan plan,SurfHeights heights) {
        public Sea(SurfField near,SurfFar far,long nanos,RapidSprayModel.Plan plan) {this(near,far,nanos,plan,null);}
    }

    private static final ExecutorService POOL=Executors.newSingleThreadExecutor(r->{
        var t=new Thread(r,"realistic-worldgen-surf");t.setDaemon(true);return t;});
    private static final AtomicBoolean BUILDING=new AtomicBoolean();
    private static volatile Sea current,previous;
    private static volatile Object owner;
    private static long built;
    // Last client observation, including requests that arrive while a survey is running.
    private static double latestX,latestZ;
    private static LocalWeatherView.Wind latestWind;
    private static boolean windAuthorityKnown,lastLocalFresh;
    private static volatile boolean fallbackRefreshPending;
    /** The weather last built for, held to steps: a change smaller than a step keeps the step it had. */
    private static float heldAngle=Float.NaN,heldSpeed,heldSwell;

    /** Keep the coast fresh for sound, spray and underwater light without requesting an open-water sheet. */
    public static SurfField field(ClientLevel level,double camX,double camZ) {
        var s=request(level,camX,camZ,false);
        return s==null?null:s.near;
    }
    /** The whole build to draw, or null. */
    public static Sea sea(ClientLevel level,double camX,double camZ) {
        var s=request(level,camX,camZ,true);
        return s==null||s.far==null?null:s;
    }

    // Keep a requested sheet complete across subsequent sound refreshes until the level changes.
    static int sheetSide(Sea have,boolean sheet) {
        return sheet||(have!=null&&have.far!=null)?farSize(WaveDistance.blocks()):0;
    }

    static boolean needsScan(Sea have,double camX,double camZ,int farSide) {
        return have==null
                ||Math.abs(camX-(have.near.originX+SIZE/2.))>DRIFT||Math.abs(camZ-(have.near.originZ+SIZE/2.))>DRIFT
                ||(farSide!=0&&(have.far==null||have.far.size!=farSide));
    }

    private static boolean stale(Sea field,double x,double z,LocalWeatherView.Wind wind) {
        return needsScan(field,x,z,0)
                ||SurfWindAuthority.requiresRefresh(field.near.sea.windX(),field.near.sea.windZ(),wind);
    }

    // A reversal can make the resident coast valid again. Keep it in that case, but allow progress when
    // the boat outruns both fields. Sheet size and age alone never disqualify an arriving coast.
    static boolean superseded(Sea have,Sea next,double x,double z,LocalWeatherView.Wind wind) {
        return !stale(have,x,z,wind)&&stale(next,x,z,wind);
    }

    private static synchronized Sea request(ClientLevel level,double camX,double camZ,boolean sheet) {
        var have=current;
        if(owner!=level) {current=null;previous=null;have=null;owner=level;heldAngle=Float.NaN;windAuthorityKnown=false;lastLocalFresh=false;fallbackRefreshPending=false;}
        int farSide=sheetSide(have,sheet);
        var local=LocalWeatherView.wind(level);
        latestX=camX;latestZ=camZ;latestWind=local;
        boolean localFresh=local!=null;
        boolean mismatchAtExpiry=false;
        if(windAuthorityKnown&&lastLocalFresh&&!localFresh&&have!=null) {
            // Observe fallback once, on the exact freshness edge. Persist only the decision so ordinary time wobble
            // cannot request a rebuild each frame while the asynchronous field is being made.
            double[] fallback=AirWind.sea(level,camX,camZ,level.getGameTime(),level.getRainLevel(1),level.getThunderLevel(1));
            mismatchAtExpiry=SurfWindAuthority.fallbackRequiresRefresh(have.near.sea.windX(),have.near.sea.windZ(),
                fallback[0]*fallback[2],fallback[1]*fallback[2]);
        }
        fallbackRefreshPending=SurfWindAuthority.expiryPending(windAuthorityKnown,lastLocalFresh,localFresh,
            fallbackRefreshPending,mismatchAtExpiry);
        windAuthorityKnown=true;lastLocalFresh=localFresh;
        boolean want=needsScan(have,camX,camZ,farSide)
                // Do not leave a wind-driven surface pointing against a fresh authoritative reversal until the ordinary
                // eight-second refresh. The normal field handoff still crossfades; swell keeps its own direction.
                ||SurfWindAuthority.requiresRefresh(have.near.sea.windX(),have.near.sea.windZ(),local)
                ||fallbackRefreshPending
                ||System.currentTimeMillis()-built>STALE_MILLIS;
        if(want&&BUILDING.compareAndSet(false,true)) {
            int ox=Math.floorDiv((int)Math.floor(camX)-SIZE/2,SNAP)*SNAP,oz=Math.floorDiv((int)Math.floor(camZ)-SIZE/2,SNAP)*SNAP;
            int fx=ox+SIZE/2-farSide/2,fz=oz+SIZE/2-farSide/2;
            int seaLevel=level.getSeaLevel();
            var weather=weather(level,ox+SIZE/2.,oz+SIZE/2.);
            boolean fallbackBuild=local==null&&fallbackRefreshPending;
            if(fallbackBuild)fallbackRefreshPending=false; // consume the freshness edge once, even if terrain races the build
            POOL.execute(()->{
                try {
                    // At low wave distances the near field actually extends beyond the far field.
                    var scan=farSide==0?null:new SurfHeights.Scan(Math.min(ox,fx),Math.min(oz,fz),Math.max(SIZE,farSide));
                    var sampler=new LevelSurfSampler(level,scan);
                    var near=SurfField.build(sampler,ox,oz,SIZE,seaLevel,weather);
                    var far=scan==null?null:SurfFar.build(sampler,fx,fz,farSide,near);
                    var plan=RapidSprayModel.plan(near);
                    var heights=scan==null?null:scan.finish(sampler::neighbourHeight);
                    handOver(level,new Sea(near,far,System.nanoTime(),plan,heights));
                } catch(Throwable ignored) {
                    // A chunk going out from under the scan is normal and is not worth a log line a frame. The old
                    // field stands until the next attempt.
                } finally {BUILDING.set(false);}
            });
        }
        return have;
    }
    /** The build being faded OUT, and how far the fade has gone (1 when there is nothing to fade). */
    public static Sea fading() {return previous;}
    public static float fade(Sea to) {
        if(previous==null||to==null) return 1;
        float t=(System.nanoTime()-to.nanos)/1e9F/FADE_SECONDS;
        if(t>=1) {previous=null;return 1;}
        return Math.max(0,t);
    }

    // Serialize just publication with requests and disconnect. All terrain and lighting work stays outside.
    private static synchronized void handOver(ClientLevel level,Sea next) {
        var was=current;
        if(owner!=level||superseded(was,next,latestX,latestZ,latestWind)) return;
        built=System.currentTimeMillis();
        if(was!=null&&was.far==null) was=null; // Only a previous sheet can be drawn during the fade.
        // The same corner and the same weather is the same field, drawn the same: no fade.
        boolean same=was!=null&&was.near.originX==next.near.originX&&was.near.originZ==next.near.originZ
                &&was.near.sea.equals(next.near.sea)&&java.util.Arrays.equals(was.near.dirX,next.near.dirX)
                &&java.util.Arrays.equals(was.near.dirZ,next.near.dirZ);
        previous=same?null:was;
        current=next;
    }
    static int farSize(int distance) {return (distance+DRIFT+SNAP)*2+SIZE%SNAP;}

    /** R370. The field already built for this level, WITHOUT asking for a new one.
     *
     *  Read the same field that supplied the current voices and spray plan, without starting another survey. */
    public static SurfField current(ClientLevel level) {var s=current;return owner==level&&s!=null?s.near:null;}

    /** RL-13. The spray emitters of the field already built for this level, WITHOUT asking for a new one: where a rapid
     *  throws spray, found in the very field the foam and the voice read. Null when there is no field yet; empty where
     *  nothing in it is running. */
    public static RapidSprayModel.Plan emitters(ClientLevel level) {var s=current;return owner==level&&s!=null?s.plan:null;}

    /** Forgets everything on leaving a world, so no coast is ever drawn over another one's water. */
    public static synchronized void forget() {latestWind=null;current=null;previous=null;owner=null;heldAngle=Float.NaN;windAuthorityKnown=false;lastLocalFresh=false;fallbackRefreshPending=false;}

    /** The weather to build for, held to steps: the wind's direction to seven and a half degrees, its speed to half a
     *  metre a second, the swell to a twentieth of a block, each changing only once the real value is most of a step
     *  past the held one. So the field only changes when the weather really has. */
    static SurfField.Sea weather(ClientLevel level,double x,double z) {
        long time=level.getGameTime();
        float rain=level.getRainLevel(1),thunder=level.getThunderLevel(1);
        double[] fallback=AirWind.sea(level,x,z,time,rain,thunder),swell=AirWind.swell(level,x,z,time,rain,thunder);
        var wind=SurfWindAuthority.select(fallback[0]*fallback[2],fallback[1]*fallback[2],LocalWeatherView.wind(level));
        float angle=(float)Math.atan2(wind.z(),wind.x()),speed=(float)Math.hypot(wind.x(),wind.z()),height=(float)swell[2];
        final float A=(float)(Math.PI/24);
        if(Float.isNaN(heldAngle)) {heldAngle=Math.round(angle/A)*A;heldSpeed=Math.round(speed*2)/2F;heldSwell=Math.round(height*20)/20F;}
        float turn=(float)Math.IEEEremainder(angle-heldAngle,2*Math.PI);
        if(Math.abs(turn)>A*.75F) heldAngle=Math.round(angle/A)*A;
        if(Math.abs(speed-heldSpeed)>.4F) heldSpeed=Math.round(speed*2)/2F;
        if(Math.abs(height-heldSwell)>.04F) heldSwell=Math.round(height*20)/20F;
        float sx=(float)swell[0],sz=(float)swell[1];
        // The swell's own direction too, to the same steps.
        float sa=Math.round((float)Math.atan2(sz,sx)/A)*A;
        return new SurfField.Sea((float)Math.cos(heldAngle)*heldSpeed,(float)Math.sin(heldAngle)*heldSpeed,heldSwell,
                (float)Math.cos(sa),(float)Math.sin(sa));
    }

    /** Which way the wind is blowing over the sea here, in radians, and how hard in metres a second: for anything that
     *  wants the same weather the waves were built for. */
    public static float windAngle(ClientLevel level) {var f=current(level);return f==null?0:(float)Math.atan2(f.runZ,f.runX);}
    public static float windSpeed(ClientLevel level,float partialTick) {var f=current(level);return f==null?0:f.windSpeed;}
}
