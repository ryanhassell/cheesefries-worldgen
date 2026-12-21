package org.realisticworldgen.client;

import net.minecraft.server.level.ParticleStatus;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.fabric.AtmosphereContent;
import java.util.ArrayList;
import java.util.List;

/** R368. Shafts of daylight, with dust turning in the beam.
 *
 *  A shaft is not a decoration hung under a hole: it is the volume of air a hole lets the sun into, and everything about
 *  it follows from that. It stands where a roof has a hole in it and dark air under the hole -- a tiankeng's collapse
 *  (R268), an anchialine cave's opening (R275), a cave mouth, a gap in a forest canopy. It LEANS with the sun, because a
 *  beam is the sun's own rays and not a vertical column, so the same hole throws its light against the west wall in the
 *  morning, down onto the floor at noon and against the east wall in the evening. It GOES OUT when the sun is not over
 *  the hole at all, which in a deep collapse is most of the day and is why the hour it does arrive is worth walking to.
 *  It weakens in rain and dies at dusk.
 *
 *  FINDING THE HOLE, cheaply. A sweep in the manner of {@link WaterfallSpray} walks {@link #COLUMNS} columns a tick of a
 *  square {@link #RADIUS} blocks round the player, in an order that covers the whole square every few seconds with no
 *  visible scan line. A column costs one heightmap read; the great majority are thrown out by two more, because a hole is
 *  a column whose own open sky begins at least {@link #DROP} blocks BELOW its neighbours' -- which is what a collapse, a
 *  cave mouth and a canopy gap all are, and what open country is not. Only a column that survives that pays for the
 *  confirmation: that the air under the hole really is air, and that a few blocks to the side of it the sky light has
 *  gone, since a beam is only a beam when there is darkness beside it.
 *
 *  DRAWING IT. From the hole, a ray is cast along the sun's own direction until it meets a block or runs out; that ray is
 *  the beam, and where it stops is where the light lands. The faint light of the beam itself ({@link SunHazeParticle}) is
 *  laid through the prism of light under the hole, told how strong the beam is, and drawn lit rather than lit by the
 *  dark chamber it hangs in. The dust that once turned in it was cut from play, and stays cut. Nothing is spawned in a
 *  block, nothing is spawned behind the player, and the whole effect bids for its particles like every other and thins
 *  with the rest. */
final class SunShafts implements AirEffect {
    static final int RADIUS=28,COLUMNS=72,SHAFTS=6,CLUSTER_EVERY=20;
    /** How far below its neighbours a column's sky must begin before it counts as a hole in a roof, and the sky light at
     *  which the air beside a beam counts as dark. Both are {@link SunShaftGeometry}'s, where the test they belong to
     *  lives and is checked. */
    static final int DROP=SunShaftGeometry.DROP,DARK=SunShaftGeometry.DARK;
    /** The sun must be at least this far above the horizon for a beam to carry. */
    static final double LOW_SUN=.12;

    /** One hole found by the sweep: the floor under it, the roof it is a hole in, and how wide it is. */
    private record Hole(int x,int floor,int roof,int radius,long seen) {}

    private final java.util.Map<Long,Hole> holes=new java.util.HashMap<>();
    private List<SunShaftGeometry.Beam> beams=List.of();
    private int cursor,gate;
    private Object lastLevel;
    private static final int SIDE=2*RADIUS+1,AREA=SIDE*SIDE,STRIDE=stride();
    private static int stride() {
        int s=(int)(AREA*.618);
        while(gcd(s,AREA)!=1) s++;
        return s;
    }
    private static int gcd(int a,int b) {return b==0?a:gcd(b,a%b);}

    @Override public String name() {return "sun shafts";}
    @Override public double cap() {return 64;}

    @Override public double want(Air.State s) {
        // SUN_HAZE is an ordinary particle. Minimal discards it at every distance.
        if(s.particles==ParticleStatus.MINIMAL) {
            beams=List.of();holes.clear();gate=0;lastLevel=null;return 0;
        }
        if(!s.sunUp||s.sunY<LOW_SUN||s.rain>.85F||s.underwater) {beams=List.of();holes.clear();return 0;}
        sweep(s);
        if(beams.isEmpty()) return 0;
        double want=0;
        for(var beam:beams) want+=beam.strength()*beam.length()*.22;
        return want;
    }

    @Override public void emit(Air.State s,double share) {
        if(beams.isEmpty()||share<=0) return;
        double total=0;
        for(var beam:beams) total+=beam.strength()*beam.length();
        if(total<=0) return;
        for(var beam:beams) {
            // Asked for from play: "i think we have too many particles... cave dust are nos". The beam itself stays --
            // it is the effect -- and the dust that turned in it does not, in a cave or anywhere else.
            int motes=Air.count(s,share*beam.strength()*beam.length()/total);
            for(int i=0;i<motes;i++) scatter(s,beam);
        }
    }

    /** One disc of the beam's own light, somewhere along it. */
    private void scatter(Air.State s,SunShaftGeometry.Beam beam) {
        var random=s.random;
        double t=random.nextDouble();
        var p=SunShaftGeometry.point(beam,t,random.nextDouble()*Math.PI*2,Math.sqrt(random.nextDouble()));
        double x=p[0],y=p[1],z=p[2];
        if(!Air.inSight(s,x,y,z)) return;
        if(!s.level.getBlockState(s.scratch.set((int)Math.floor(x),(int)Math.floor(y),(int)Math.floor(z))).isAir()) return;
        // Weaker down the beam, as the light is scattered out of it on the way.
        double strength=beam.strength()*(1-.35*t);
        // The dust drifts with the air the beam warms, which is a slow lift under the hole and nothing much beside it.
        double drift=.0010+.0015*s.random.nextDouble();
        Air.draw(s,AtmosphereContent.SUN_HAZE,x,y,z,
                s.windX*.25+ (random.nextDouble()-.5)*drift,strength,s.windZ*.25+(random.nextDouble()-.5)*drift);
    }

    /** The sweep, and the rebuild of the beams from the holes it has found. */
    private void sweep(Air.State s) {
        var level=s.level;
        if(level!=lastLevel) {holes.clear();beams=List.of();lastLevel=level;}
        int px=s.player.getBlockX(),pz=s.player.getBlockZ();
        long now=s.time;
        var pos=s.scratch;
        for(int i=0;i<COLUMNS;i++) {
            cursor=(cursor+STRIDE)%AREA;
            int x=px-RADIUS+cursor%SIDE,z=pz-RADIUS+cursor/SIDE;
            long key=BlockPos.asLong(x,0,z);
            var hole=hole(s,pos,x,z,now);
            if(hole==null) holes.remove(key); else holes.put(key,hole);
        }
        if(--gate<=0) {
            gate=CLUSTER_EVERY;
            long stale=now-2L*AREA/COLUMNS-10;
            holes.values().removeIf(h->h.seen<stale||Math.abs(h.x-px)>RADIUS+8);
            // A hole's key carries its z; the record carries its x, so the map's own keys are read back for position.
            beams=build(s);
        }
    }

    /** Whether this column is a hole in a roof with dark air under it, and how wide the hole is.
     *
     *  R399 note: every heightmap read below is {@code MOTION_BLOCKING}, WITH the leaves, and that is deliberate here
     *  and nowhere else in the lane. A gap in a forest canopy is one of the four holes R368 names, and a canopy is a
     *  roof: read past the leaves and a wood becomes one big hole with no beam in it. */
    private Hole hole(Air.State s,BlockPos.MutableBlockPos pos,int x,int z,long now) {
        var found=SunShaftGeometry.hole(columns(s,pos),x,z,s.player.getBlockY());
        return found==null?null:new Hole(x,found.floor(),found.roof(),found.radius(),now);
    }

    /** The world as the hole test reads it. The test itself is {@link SunShaftGeometry#hole}, where it can be checked
     *  against a slot canyon, a roofed slot with a gap in it and a plain without a world. */
    private SunShaftGeometry.Columns columns(Air.State s,BlockPos.MutableBlockPos pos) {
        var level=s.level;
        return new SunShaftGeometry.Columns() {
            // R399: this one heightmap read keeps the leaves in, because a gap in a canopy is a hole in a roof and a
            // canopy is the roof. Reading past them would make a whole wood one hole with no beam in it.
            @Override public int surface(int x,int z) {return org.realisticworldgen.fabric.Heights.free(level,Heightmap.Types.MOTION_BLOCKING,x,z);}
            @Override public boolean air(int x,int y,int z) {return level.getBlockState(pos.set(x,y,z)).isAir();}
            @Override public int sky(int x,int y,int z) {return level.getBrightness(LightLayer.SKY,pos.set(x,y,z));}
        };
    }

    /** The beams: the nearest holes, merged where they are the same hole, each cast along the sun until it lands. */
    private List<SunShaftGeometry.Beam> build(Air.State s) {
        if(holes.isEmpty()) return List.of();
        var keys=new ArrayList<>(holes.keySet());
        keys.sort((a,b)->Double.compare(range(s,a),range(s,b)));
        var out=new ArrayList<SunShaftGeometry.Beam>();
        var taken=new ArrayList<long[]>();
        for(var key:keys) {
            if(out.size()>=SHAFTS) break;
            int x=BlockPos.getX(key),z=BlockPos.getZ(key);
            // One hole, one beam: columns within a few blocks of one already taken are the same opening.
            boolean same=false;
            for(var t:taken) if(Math.abs(t[0]-x)<=6&&Math.abs(t[1]-z)<=6) {same=true;break;}
            if(same) continue;
            var hole=holes.get(key);
            var beam=cast(s,x+.5,hole.roof-.5,z+.5,hole.radius,hole.floor);
            if(beam!=null) {out.add(beam);taken.add(new long[]{x,z});}
        }
        return out;
    }
    private double range(Air.State s,long key) {
        double dx=BlockPos.getX(key)+.5-s.x,dz=BlockPos.getZ(key)+.5-s.z;
        return dx*dx+dz*dz;
    }

    /** The beam from one hole: {@link SunShaftGeometry} does the ray, this decides how strong it is and whether it is
     *  worth drawing at all from where the player stands. */
    private SunShaftGeometry.Beam cast(Air.State s,double x,double y,double z,int radius,int floor) {
        var level=s.level;var pos=s.scratch;
        SunShaftGeometry.Solid solid=(bx,by,bz)->!level.getBlockState(pos.set(bx,by,bz)).isAir();
        var beam=SunShaftGeometry.cast(solid,x,y,z,.35+radius*.62,floor,s.sunX,s.sunY,s.sunZ,1);
        if(beam==null) return null;
        double distance=s.distance(x+beam.dx()*beam.length()*.5,y+beam.dy()*beam.length()*.5,z+beam.dz()*beam.length()*.5);
        double near=Air.fade(distance,20,RADIUS+24);
        if(near<=0) return null;
        // A high sun makes a strong beam, rain washes it out, and a narrow hole in a big roof makes the strongest one of
        // all, because the contrast with the dark round it is what a beam actually is.
        double strength=Math.min(1,(s.sunY-LOW_SUN)/.55)*(1-s.rain*.8)*near*(1-s.night*.6)*(1.05-.04*Math.min(10,radius));
        if(strength<=.02) return null;
        return new SunShaftGeometry.Beam(beam.x(),beam.y(),beam.z(),beam.dx(),beam.dy(),beam.dz(),beam.length(),
                beam.radius(),Math.min(1,strength));
    }
}
