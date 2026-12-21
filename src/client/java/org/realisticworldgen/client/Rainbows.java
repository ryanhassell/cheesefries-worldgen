package org.realisticworldgen.client;

import net.minecraft.util.RandomSource;
import org.realisticworldgen.fabric.AtmosphereContent;
import java.util.List;

/** R368. A rainbow stands in waterfall spray, and in the sky after rain.
 *
 *  Both bows are the same bow, drawn by {@link RainbowGeometry}: the ring of directions about forty-one degrees from the
 *  antisolar point, which is the direction straight away from the sun through the player's own eye. The only difference
 *  between them is where the WATER is along those directions.
 *
 *  IN SPRAY. The mod already knows where every plunge is, because {@link WaterfallSpray} sweeps for them to throw the
 *  spray; those plunges are read back here as clouds of drops, and a patch of bow is drawn wherever a direction on the
 *  ring runs into one. So the bow only appears at a fall big enough to throw a real cloud, only when the sun is low and
 *  behind the player, and only as much of the arc as the cloud actually covers -- which is how a waterfall's bow really
 *  behaves: a short bright piece of arc standing in the mist, not a bow in the sky.
 *
 *  AFTER RAIN. When a shower ends and the sun is out, the drops are still falling and still in the air for a while, so
 *  the bow stands in the quarter of the sky opposite the sun for about a minute and fades. It needs sky over the player's
 *  head, since a bow seen from inside a cave is a bow seen through rock.
 *
 *  WHY IT COMES AND GOES. The bow's radius is 41 degrees, so with the sun higher than that the whole ring is under the
 *  ground and there is nothing to see; it climbs as the sun drops and is at its biggest with the sun near the horizon.
 *  That is not a rule added on top -- it falls out of the geometry, and it is why the mod's bows are a morning and
 *  evening thing without a single line saying so. */
final class Rainbows implements AirEffect {
    /** How long after the rain stops the sky keeps its drops, in ticks. */
    static final int AFTER_RAIN=1400;
    /** How far out the sky bow's patches are placed. It is a direction, so the distance changes nothing about how it
     *  looks; it is chosen only to sit beyond the trees and inside the fog. */
    static final double NEAR_SKY=55,FAR_SKY=110;
    /** How far a spray bow can be seen from. */
    static final double SPRAY_REACH=44;
    /** Patches a tick at a full-strength bow. One lives a couple of seconds, so about two hundred stand at once, which
     *  is what the offline sheet showed closes a half-circle of arc without gaps in it. */
    static final double RATE_SKY=4.0,RATE_SPRAY=3.0;

    private long levelEpoch,lastTick=Long.MIN_VALUE,wetUntil=Long.MIN_VALUE;
    private double skyStrength,sprayStrength;
    private List<WaterfallSpray.Cloud> clouds=List.of();

    @Override public String name() {return "rainbows";}
    @Override public double cap() {return 12;}

    @Override public double want(Air.State s) {
        if(levelEpoch!=s.levelEpoch||s.time<lastTick) wetUntil=Long.MIN_VALUE;
        levelEpoch=s.levelEpoch;
        lastTick=s.time;
        skyStrength=0;sprayStrength=0;clouds=List.of();
        // Remember that it has rained. The client's own rain level is all that is needed: when it falls away, the air is
        // still full of water for a while, and that while is when a bow stands.
        // The wet air belongs to the previous site after a teleport. Spray has its own source below.
        if(s.localWeather&&!AtmosphereView.localPrecipitation(s)) wetUntil=Long.MIN_VALUE;
        else if(s.rain>.35F) wetUntil=s.time+AFTER_RAIN;
        if(s.underwater) return 0;
        double bow=RainbowGeometry.brightness(s.sunY);
        if(bow<=0) return 0;
        // Thunder is a black sky: no sun gets through it whatever the sun angle says.
        bow*=1-s.thunder;
        if(bow<=.02) return 0;
        // The sky bow: still-wet air, sun out, sky over the player's head.
        if(s.skyOpen&&s.time<wetUntil&&s.rain<.55F) {
            double fading=Math.min(1,(wetUntil-s.time)/(double)AFTER_RAIN*2.2);
            skyStrength=bow*fading*(1-s.rain*.4);
        }
        // The spray bow: any plunge whose cloud the ring runs into.
        clouds=WaterfallSpray.clouds();
        if(!clouds.isEmpty()) sprayStrength=bow;
        return skyStrength*RATE_SKY+(sprayStrength>0?RATE_SPRAY:0);
    }

    @Override public void emit(Air.State s,double share) {
        if(share<=0) return;
        double ax=-s.sunX,ay=-s.sunY,az=-s.sunZ;
        int patches=Air.count(s,share);
        int sky=skyCount(s.random,patches,skyStrength,sprayStrength);
        for(int i=0;i<sky;i++) place(s,ax,ay,az,skyStrength,false);
        int spray=patches-sky;
        for(int i=0;i<spray;i++) place(s,ax,ay,az,sprayStrength,true);
    }

    /** Round the shared bid once. Splitting that count leaves the exact remainder for the spray. */
    static int skyCount(RandomSource random,int patches,double skyStrength,double sprayStrength) {
        if(skyStrength<=0) return 0;
        if(sprayStrength<=0) return patches;
        double skyBid=skyStrength*RATE_SKY;
        return AirBudget.count(random,patches*skyBid/(skyBid+RATE_SPRAY));
    }

    /** One patch of arc, at a random azimuth round the bow. */
    private void place(Air.State s,double ax,double ay,double az,double strength,boolean inSpray) {
        if(strength<=0) return;
        var random=s.random;
        var d=RainbowGeometry.direction(ax,ay,az,random.nextDouble()*Math.PI*2);
        // A bow below the horizon is a bow in the ground. The spray bow is allowed a little further down, because the
        // mist at a plunge really does stand below a player looking over the lip at it.
        if(d[1]<(inSpray?-.35:.03)) return;
        double range;
        if(inSpray) {
            range=-1;
            for(var cloud:clouds) {
                double t=RainbowGeometry.hit(s.x,s.y,s.z,d[0],d[1],d[2],cloud.x(),cloud.y(),cloud.z(),cloud.radius());
                if(t<0||t>SPRAY_REACH) continue;
                // Deeper into the cloud than its very skin, so the bow stands IN the mist rather than on its surface.
                double into=t+cloud.radius()*(.2+.5*random.nextDouble());
                if(range<0||into<range) {range=into;strength=Math.min(1,strength*cloud.thickness()*1.4);}
            }
            if(range<0) return;
        } else {
            range=NEAR_SKY+random.nextDouble()*(FAR_SKY-NEAR_SKY);
        }
        double x=s.x+d[0]*range,y=s.y+d[1]*range,z=s.z+d[2]*range;
        if(!Air.inSight(s,x,y,z)) return;
        // The band is turned by the OUTWARD direction it is handed, and dimmed by how long that vector is.
        var out=RainbowGeometry.outward(ax,ay,az,d[0],d[1],d[2]);
        Air.draw(s,AtmosphereContent.RAINBOW,x,y,z,out[0]*strength,out[1]*strength,out[2]*strength);
    }
}
