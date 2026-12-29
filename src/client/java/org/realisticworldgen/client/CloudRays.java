package org.realisticworldgen.client;

import org.realisticworldgen.client.clouds.CloudDistanceFade;
import org.realisticworldgen.client.clouds.ShadowMask;
import org.realisticworldgen.fabric.AtmosphereContent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntBinaryOperator;

/** R368. Light coming down through a break in the cloud.
 *
 *  THE CAUSE, and it is the whole gate. Sunbeams through cloud are seen when the sun is BEHIND a cloud from where the
 *  player stands and there are gaps in the cloud round it: the light through each gap is a column of lit air laid along
 *  the sun's own direction, and because every column is parallel to the line from the player's eye to the sun, they
 *  are seen converging on the hidden sun like the spokes of a wheel. So nothing here happens at random. The line from
 *  the player to the sun must pass through a cloud cell the shared {@link ShadowMask} holds, the same clouds the player
 *  sees; the gaps are the empty cells beside cloud cells round the point that line meets the layer; and each beam leaves its gap along minus
 *  the sun's direction and stops where it meets the ground, read off the column past any canopy. Turn clouds off and
 *  there is no cloud for light to come through, and nothing is drawn.
 *
 *  THE HOUR AND THE AIR. A beam is only seen against air with something in it to scatter the light, and it is seen
 *  best with a low sun, whose light has come a long way through that air: so the beams are strongest in the morning
 *  and the evening, thin out as the sun climbs and are gone past {@link #HIGH}, and are stronger after rain, when the
 *  air is still full of water, on {@link AirStorm#drying}'s own curve. None under rain or a storm, where the sun is not
 *  there to make them, none from above the cloud or under the ground.
 *
 *  THE PARTICLES. A beam a dozen blocks across and a hundred and fifty long cannot be drawn in specks; it is a handful
 *  of long, very faint lengths of light ({@link SunbeamParticle}) laid along it, overlapping, each turned about the
 *  beam's own axis to face the player, each drifting with the break in the cloud it came through. {@link #BEAMS} beams
 *  at most, and a few lengths a SECOND between them. */
final class CloudRays implements AirEffect {
    /** Ticks between one reading of the sky and the next, and how many cells round the sun's line are read. */
    static final int GATE=10,AROUND=3,BEAMS=4;
    /** The block span of one survey cell (the retired Wave-1 near tier's cell), so the gap survey keeps its reach. */
    static final int SURVEY_CELL=32;
    /** The sun elevations, as the sine, between which beams are drawn. */
    static final double LOW=.06,HIGH=.80;
    /** The longest beam followed, the step it is followed in, and the shortest worth drawing, in blocks. */
    static final double REACH=260,STEP=6,SHORTEST=30;
    /** How many lengths overlap at any point of a beam. */
    static final double COVER=2.5;
    // A veil that takes out less than about 39% of vertical light still admits a shaft.
    // The same threshold must hold for the sun sight line, the gap and its edges.
    static final double MIN_FAIR_TAU=.5;

    private record Beam(double x,double y,double z,double length,double strength,double sourceRange) {}
    private final List<Beam> beams=new ArrayList<>();
    private final Air.SurveyClock clock=new Air.SurveyClock();
    private int gate;
    private long dampUntil;

    @Override public String name() {return "rays through the cloud";}
    @Override public double cap() {return 3;}

    @Override public double want(Air.State s) {
        // A different level can have the same tick and sun angle. Discard its
        // predecessor's gaps and dampness before recording any new rain.
        if(clock.changed(s)) {
            beams.clear();gate=0;dampUntil=s.time;
        }
        if(s.rain>.35F) dampUntil=s.time+AirStorm.WET;
        if(s.skipCloudParticles()) {
            beams.clear();gate=0;return 0;
        }
        if(s.underwater||s.underground||!s.skyOpen||!s.sunUp||s.sunY<LOW||s.sunY>HIGH||s.rain>.2F||s.thunder>.05F) {
            beams.clear();return 0;
        }
        if(--gate<=0) read(s);
        double want=0;
        for(var beam:beams) want+=rate(beam);
        return want;
    }
    /** Lengths a tick to keep a beam covered {@link #COVER} deep. */
    private static double rate(Beam beam) {
        // The slider can move between surveys. Fade the source, not the light along its path to the player.
        return COVER*beam.length/SunbeamParticle.LENGTH/SunbeamParticle.LIFE
                *CloudDistanceFade.opacity(beam.sourceRange,CloudDistanceFade.fadeEnd());
    }

    /** Whether the sun is behind cloud from here, and if it is, the beams through the gaps round it. */
    private void read(Air.State s) {
        survey(s,ShadowMaskSource.current(s),s::top);
    }

    void survey(Air.State s,ShadowMask mask,IntBinaryOperator top) {
        gate=GATE;
        beams.clear();
        if(mask==null) return;
        readHits(s,(x,y,z,dx,dy,dz,fair)->{
            var hit=mask.first(x,y,z,dx,dy,dz,fair,MIN_FAIR_TAU);
            return hit==null?null:new CloudShadowVolume.Hit(hit.x(),hit.y(),hit.z());
        },ShadowMask.CELL_BLOCKS,ShadowMask.HALF_SPAN,top);
    }

    /** The gap survey and the beam walk over the shared mask's cloud query (CR8). {@code step} is the cell size the gaps are
     *  read at, and the survey reaches the same {@code AROUND × SURVEY_CELL} blocks at any step. */
    private void readHits(Air.State s,CloudShadowVolume.Hits hits,int step,double reach,IntBinaryOperator top) {
        var hit=hits.first(s.x,s.y,s.z,s.sunX,s.sunY,s.sunZ,false);
        if(hit==null)return;
        double end=CloudDistanceFade.fadeEnd();
        double sunRange=Math.hypot(hit.x()-s.x,hit.z()-s.z);
        if(sunRange>reach||CloudDistanceFade.opacity(sunRange,end)<=0)return;
        double px=hit.x(),pz=hit.z();
        double damp=s.time<dampUntil?AirStorm.drying(AirStorm.WET-(dampUntil-s.time)):0;
        double sun=Math.clamp((HIGH-s.sunY)/(HIGH-.45),0,1)*Math.clamp((s.sunY-LOW)/.05,0,1);
        double strength=(.45+.55*damp)*sun;
        if(strength<.05)return;
        int cx=(int)Math.floor(px/step),cz=(int)Math.floor(pz/step);
        int around=AROUND*SURVEY_CELL/step;
        record Gap(double x,double y,double z,double distance,double sourceRange) {}
        var gaps=new ArrayList<Gap>();
        var heights=new java.util.HashMap<Long,Double>();
        for(int dz=-around;dz<=around;dz++)for(int dx=-around;dx<=around;dx++) {
            double gx=(cx+dx+.5)*step,gz=(cz+dz+.5)*step;
            double gapRange=Math.hypot(gx-s.x,gz-s.z);
            if(gapRange>reach)continue;
            if(Double.isFinite(mappedBase(heights,hits,cx+dx,cz+dz,s.y,step)))continue;
            double edge=Double.POSITIVE_INFINITY,edgeRange=Double.POSITIVE_INFINITY;
            for(int side=0;side<4;side++) {
                int nx=cx+dx+(side==0?1:side==1?-1:0),nz=cz+dz+(side==2?1:side==3?-1:0);
                double base=mappedBase(heights,hits,nx,nz,s.y,step);
                if(!Double.isFinite(base)||base>edge)continue;
                double range=Math.hypot((nx+.5)*step-s.x,(nz+.5)*step-s.z);
                if(base<edge||range<edgeRange) {edge=base;edgeRange=range;}
            }
            double sourceRange=Math.max(sunRange,Math.max(gapRange,edgeRange));
            if(!Double.isFinite(edge)||hits.first(gx,edge+.1,gz,s.sunX,s.sunY,s.sunZ,false)!=null)continue;
            gaps.add(new Gap(gx,edge,gz,Math.hypot(gx-px,gz-pz),sourceRange));
        }
        gaps.sort((a,b)->Double.compare(a.distance(),b.distance()));
        for(var gap:gaps) {
            if(beams.size()>=BEAMS)break;
            double length=0;
            for(double t=STEP;t<=REACH;t+=STEP) {
                double x=gap.x()-s.sunX*t,y=gap.y()-s.sunY*t,z=gap.z()-s.sunZ*t;
                if(y<=top.applyAsInt((int)Math.floor(x),(int)Math.floor(z))+1||y<s.y-40)break;
                length=t;
            }
            if(length>=SHORTEST)beams.add(new Beam(gap.x(),gap.y(),gap.z(),length,strength,gap.sourceRange()));
        }
    }

    /** Adjacent gaps share the same edge samples; each grid position is intersected only once per survey. */
    private static double mappedBase(java.util.Map<Long,Double> cache,CloudShadowVolume.Hits hits,int x,int z,double y,int step) {
        long key=(long)x<<32^(z&0xffffffffL);
        return cache.computeIfAbsent(key,ignored->{
            var hit=hits.first((x+.5)*step,y,(z+.5)*step,0,1,0,false);
            return hit==null?Double.POSITIVE_INFINITY:hit.y();
        });
    }

    @Override public void emit(Air.State s,double share) {
        if(share<=0||beams.isEmpty()) return;
        double total=0;
        for(var beam:beams) total+=rate(beam);
        if(total<=0) return;
        var random=s.random;
        for(var beam:beams) {
            double weight=rate(beam);
            if(weight<=0)continue;
            int count=Air.count(s,share*weight/total);
            for(int i=0;i<count;i++) {
                double t=random.nextDouble()*beam.length;
                double x=beam.x-s.sunX*t,y=beam.y-s.sunY*t,z=beam.z-s.sunZ*t;
                if(!Air.inSight(s,x,y,z)) continue;
                if(!s.level.getBlockState(s.scratch.set((int)Math.floor(x),(int)Math.floor(y),(int)Math.floor(z))).isAir()) continue;
                // The beam's own axis, down the sun's line, its length saying how bright.
                Air.draw(s,AtmosphereContent.SUNBEAM,x,y,z,-s.sunX*beam.strength,-s.sunY*beam.strength,-s.sunZ*beam.strength);
            }
        }
    }
}
