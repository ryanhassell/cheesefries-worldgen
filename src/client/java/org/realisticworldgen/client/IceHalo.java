package org.realisticworldgen.client;

import org.realisticworldgen.client.clouds.CloudDistanceFade;
import org.realisticworldgen.client.clouds.ShadowMask;
import org.realisticworldgen.fabric.AtmosphereContent;

/** R368. A halo and sun dogs in the ice cloud over cold country.
 *
 *  WHERE THE ICE IS. Over cold country the cloud is ice, and a halo stands in ice cloud and nowhere else -- so this draws
 *  a piece of halo ONLY WHERE THE RING PASSES THROUGH A CLOUD THE PLAYER CAN SEE, cell for cell, and nothing across the
 *  clear sky between the clouds. It is the same rule the waterfall's bow keeps with its spray, and it is why the ring a
 *  player sees is broken into arcs that move with the clouds rather than hung whole in the sky. The clouds are the
 *  shared {@link ShadowMask} (the clouds the player sees); "cold country" is the biome's own temperature, at or below {@link #COLD}, which is
 *  the snowy and the taiga country and not the temperate.
 *
 *  WHERE THE LIGHT GOES is {@link AirHalo}'s: the ring at the wedge's minimum deviation round the sun, red on its inner
 *  edge, and two sun dogs level with the sun that move out from the ring as the sun climbs and are gone above about
 *  sixty-one degrees. A dog is drawn only where its own direction meets cloud. Both are the sun's real direction from
 *  the game's own sun angle, so a dog stands where it would in the sky that is drawn, at whatever hour.
 *
 *  WHAT IT IS NOT. No halo in rain or storm, where the sun is gone; none from above the clouds or under the ground; and
 *  none while {@link ColdAir}'s diamond dust is in the air, which already draws the halo that stands in it -- one ring
 *  round the sun is the most there should ever be. The patches are {@link RainbowParticle}s, turned so their red edge
 *  faces the sun, at a fraction of a bow's brightness, because a halo is a pale thing and a dog is the brightest part of
 *  it. */
final class IceHalo implements AirEffect {
    /** How cold the biome must be for its cloud to be ice. */
    static final float COLD=.30F;
    /** Where along a direction a patch is drawn. It is a direction, so the distance changes nothing but whether terrain
     *  can stand in front of it. */
    static final double RANGE=100;
    /** Sectors the ring is read in, and patches a tick for a whole ring in cloud and for each dog. */
    static final int SECTORS=24;
    static final double RATE_RING=1.0,RATE_DOG=.3;
    /** Ticks between one read of the sky and the next: the clouds move a block every other second. */
    static final int GATE=5;
    /** How bright a halo patch and a dog patch are, against a full bow. */
    static final double RING_BRIGHT=.26,DOG_BRIGHT=.72;
    /** How far out from the sun a patch's middle stands past the edge it is drawing, in radians. A patch carries the
     *  whole spectrum across it and its red is near one side, so it is the SIDE and not the middle that belongs on the
     *  ring: about a degree, from the width of {@link RainbowGeometry#PATCH}. */
    static final double SHIFT=RainbowGeometry.PATCH*.4;

    private final Air.SurveyClock clock=new Air.SurveyClock();
    // Keep the 24 sector and two dog hit ranges so the moving draw edge never needs an extra mask survey.
    private final double[] ranges=new double[SECTORS+2];
    private double edge=CloudDistanceFade.fadeEnd();
    private final boolean[] sector=new boolean[SECTORS];
    private final boolean[] dog=new boolean[2];
    private int covered,gate;
    private double strength;

    @Override public String name() {return "ice halo";}
    @Override public double cap() {return 4;}

    @Override public double want(Air.State s) {
        if(clock.changed(s)) gate=0;
        if(s.skipCloudParticles()) {
            gate=0;covered=0;dog[0]=dog[1]=false;strength=0;return 0;
        }
        if(s.underwater||!s.skyOpen||!s.sunUp||s.sunY<.04||s.rain>.05F||s.thunder>0||s.temperature>COLD
                ||ColdAir.glittering(s)) {covered=0;dog[0]=dog[1]=false;strength=0;return 0;}
        if(--gate<=0) read(s);
        if(strength<=0) return 0;
        double end=CloudDistanceFade.fadeEnd();
        if(end!=edge) select(end);
        return strength*(RATE_RING*covered/SECTORS+RATE_DOG*((dog[0]?1:0)+(dog[1]?1:0)));
    }

    /** Which sectors of the ring, and which dogs, stand in cloud from where the player is. */
    private void read(Air.State s) {
        survey(s,ShadowMaskSource.current(s));
    }

    void survey(Air.State s,ShadowMask mask) {
        gate=GATE;
        covered=0;dog[0]=dog[1]=false;strength=0;
        if(mask==null) return;
        // Colder is more of the cloud frozen; the sun just over the horizon has too little light left to bend.
        strength=Math.clamp((COLD-s.temperature)/.6,.3,1)*Math.clamp((s.sunY-.04)/.08,0,1);
        double radius=AirHalo.halo();
        for(int i=0;i<SECTORS;i++) {
            var d=RainbowGeometry.direction(s.sunX,s.sunY,s.sunZ,(i+.5)*Math.PI*2/SECTORS,radius);
            ranges[i]=range(s,mask,d);
        }
        for(int side=0;side<2;side++) {
            var d=AirHalo.dog(s.sunX,s.sunY,s.sunZ,side==0?-1:1);
            ranges[SECTORS+side]=d==null?Double.POSITIVE_INFINITY:range(s,mask,d);
        }
        select(CloudDistanceFade.fadeEnd());
    }

    private void select(double end) {
        edge=end;
        covered=0;
        for(int i=0;i<SECTORS;i++) {
            sector[i]=visible(ranges[i],end);
            if(sector[i]) covered++;
        }
        for(int i=0;i<2;i++) dog[i]=visible(ranges[SECTORS+i],end);
    }

    private static boolean visible(double distance,double end) {
        return distance<=ShadowMask.HALF_SPAN&&CloudDistanceFade.opacity(distance,end)>0;
    }

    private static double range(Air.State s,ShadowMask mask,double[] direction) {
        var hit=CloudShadowVolume.maskFirst(mask,s.x,s.y,s.z,direction[0],direction[1],direction[2],true);
        return hit==null?Double.POSITIVE_INFINITY:Math.hypot(hit.x()-s.x,hit.z()-s.z);
    }

    @Override public void emit(Air.State s,double share) {
        if(share<=0||strength<=0) return;
        double ring=RATE_RING*covered/SECTORS,dogs=RATE_DOG*((dog[0]?1:0)+(dog[1]?1:0)),total=ring+dogs;
        if(total<=0) return;
        var random=s.random;
        int arcs=Air.count(s,share*ring/total);
        double radius=AirHalo.halo();
        for(int i=0;i<arcs;i++) {
            double azimuth=random.nextDouble()*Math.PI*2;
            int at=(int)(azimuth/(Math.PI*2)*SECTORS)%SECTORS;
            if(!sector[at]) continue;
            var d=RainbowGeometry.direction(s.sunX,s.sunY,s.sunZ,azimuth,radius+SHIFT);
            if(d[1]<.02) continue;
            patch(s,d,RING_BRIGHT*strength);
        }
        int spots=Air.count(s,share*dogs/total);
        for(int i=0;i<spots;i++) {
            int side=random.nextBoolean()?1:0;
            if(!dog[side]) side=1-side;
            if(!dog[side]) break;
            var d=AirHalo.dog(s.sunX,s.sunY,s.sunZ,side==0?-1:1,SHIFT);
            if(d==null) break;
            // A dog is a spot, a little taller than it is wide: a patch here and there within a degree of its middle.
            double jx=(random.nextDouble()-.5)*.012,jy=(random.nextDouble()-.5)*.02,jz=(random.nextDouble()-.5)*.012;
            double lx=d[0]+jx,ly=d[1]+jy,lz=d[2]+jz,l=Math.sqrt(lx*lx+ly*ly+lz*lz);
            patch(s,new double[]{lx/l,ly/l,lz/l},DOG_BRIGHT*strength);
        }
    }

    /** One patch along a direction, turned so its red edge faces the sun. */
    private void patch(Air.State s,double[] d,double brightness) {
        double range=RANGE*(.95+.1*s.random.nextDouble());
        double x=s.x+d[0]*range,y=s.y+d[1]*range,z=s.z+d[2]*range;
        if(!Air.inSight(s,x,y,z)) return;
        // RainbowParticle lays red along the vector it is handed. Away from the sun across the line of sight is where a
        // bow's red goes; a halo's and a dog's red is on the side TOWARD the sun, so the vector is turned round.
        var away=RainbowGeometry.outward(s.sunX,s.sunY,s.sunZ,d[0],d[1],d[2]);
        Air.draw(s,AtmosphereContent.RAINBOW,x,y,z,-away[0]*brightness,-away[1]*brightness,-away[2]*brightness);
    }
}
