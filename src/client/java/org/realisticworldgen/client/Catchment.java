package org.realisticworldgen.client;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;
import org.realisticworldgen.fabric.AtmosphereContent;

import java.util.ArrayList;
import java.util.List;

/** R383, and the half of it the atmosphere lane owns: the one warning a slot canyon gives.
 *
 *  A slot canyon kills people who were standing in sunshine. The storm is not over the canyon; it is over the bare
 *  rock table the canyon is cut into, ten or twenty minutes upstream, and the water arrives as a wall in a corridor a
 *  block wide with nowhere to climb. Everyone who has died in one died on a dry floor under a clear sky. So the whole
 *  of what a real slot gives a player is TWO things, and R383 is explicit that a chat message is neither of them:
 *
 *  <ul>
 *  <li>A SKY. Rain visibly falling, up the canyon and over the rim, on ground that stands well above the floor. From
 *      the floor it is a strip of grey at the top of the slot and a curtain standing on the plateau beyond it: not
 *      weather where the player is, weather somewhere they can see and cannot reach.</li>
 *  <li>A SOUND. Rain on a square mile of bare rock, heard from the bottom of a stone corridor: broad, low, reverberant
 *      and GROWING, which is the noise that makes a canyoneer start walking. It is authored for this and is not any
 *      other water in the mod: {@code water.catchment.rain}.</li>
 *  </ul>
 *
 *  THE CANYON IS FOUND BY SHAPE (R399). The lane cutting the slots is cutting them now on another branch and nothing
 *  here waits on it: {@link AirSlot} turns eight column reads into "is this a corridor, how deep, and which way does
 *  it run", so this works the day the canyons land, and works as well in a gorge, a ravine or an unplanned wash --
 *  every one of which fills in a flash flood for exactly the same reason. No biome is asked anything about it.
 *
 *  THE FLOOR MUST BE DRY, and that is a physical test too, satisfied two ways and both real. Either the floor's own
 *  column takes no precipitation at all -- the model's aridity as the ground records it, which is the same reading
 *  R367's rain curtain uses for its rain shadow, and dry country is where slot canyons are cut in the first place --
 *  or the floor is ROOFED, by its own overhangs and chockstones, so the rain that is falling cannot reach it. Where
 *  neither holds, the player is standing in the rain and does not need telling about it, and nothing is drawn.
 *
 *  UPSTREAM IS WHERE THE WATER COMES FROM, which is the high ground, and that is how it is found: both ways along the
 *  corridor's axis are surveyed and the one with more high open ground taking rain wins. That is the same answer as
 *  "uphill" in any canyon that drains, and it is an answer that does not need a gradient the client cannot measure
 *  reliably over a bending passage.
 *
 *  WHAT THIS DOES NOT DO is decide anything. It draws and it speaks; no block moves, no damage is dealt, nothing is
 *  sent to the server, and the flood itself belongs to the lane that cuts the canyons. If that lane never lands, this
 *  is a storm on the plateau seen from a gorge, which is worth seeing on its own. */
final class Catchment implements AirEffect {
    /** Below this there is no storm anywhere to warn about. */
    static final float START=.10F;
    /** How high the walls must stand for a place to be a corridor, and how far out they are looked for. */
    static final int DEEP=7,WIDTH=5;
    /** How far above the floor the player may stand and still be ON the floor. */
    static final int STANDING=3;
    /** Ticks between one survey of the country up the canyon and the next. */
    static final int GATE=20;
    /** How far up the canyon the catchment is looked for, how wide the fan is, and how many columns a sweep takes. */
    static final int CATCH_NEAR=45,CATCH_FAR=190,SAMPLES=22;
    static final double FAN=Math.toRadians(44);
    /** How far the catchment must stand above the canyon floor to be the ground the water comes off. */
    static final int RISE=8;
    /** How high over the catchment the rain falls from, and how far a streak trails downwind as it comes down. */
    static final int CLOUD=38;
    /** Particles a tick at a full storm over a full catchment. */
    static final double RATE=26;
    /** How loud the roar gets at a full storm, and how deep it is pitched. */
    static final float ROAR=.95F,PITCH=.86F;

    /** One column of the catchment: where its top is, and how far over the canyon floor it stands. */
    private record High(double x,int top,double z,double over) {}

    private final List<High> high=new ArrayList<>();
    private final int[] rise=new int[AirSlot.DIRS];
    private WaterVoice voice;
    private int gate;
    private double confine,strength;
    private double sayX,sayY,sayZ;

    @Override public String name() {return "the catchment upstream";}
    @Override public double cap() {return 40;}

    @Override public double want(Air.State s) {
        if(s.underwater||s.rain<=START) {stop();return 0;}
        if(--gate<=0) {gate=GATE;survey(s);}
        if(high.isEmpty()) {strength=0;return 0;}
        // A storm coming on is more warning than a storm going off: the bid follows the rain the client already has.
        strength=confine*Math.clamp((s.rain-START)/(.75-START),.15,1);
        return RATE*strength;
    }

    /** Everything read off the world, once a second: whether this is a corridor, whether its floor is dry, and what
     *  high ground up the canyon is taking rain. */
    private void survey(Air.State s) {
        high.clear();confine=0;
        int px=s.player.getBlockX(),pz=s.player.getBlockZ();
        int floor=s.top(px,pz);                                   // R399: the floor, never a canopy over it
        if(s.player.getBlockY()-floor>STANDING) return;           // on the floor, not on the rim and not flying
        var pos=new BlockPos.MutableBlockPos();
        // The eight rises: how far the ground stands over this floor within a few blocks, each direction.
        for(int d=0;d<AirSlot.DIRS;d++) {
            var step=AirSlot.step(d);
            int highest=0;
            for(int r=1;r<=WIDTH;r++) highest=Math.max(highest,s.top(px+step[0]*r,pz+step[1]*r)-floor);
            rise[d]=highest;
        }
        confine=AirSlot.confine(rise,DEEP);
        if(confine<=0) return;
        // The floor is dry either because the model gave this column no moisture, or because the slot has a roof on it.
        var here=s.level.getBiome(pos.set(px,floor+1,pz));
        boolean arid=here.value().getPrecipitationAt(pos,s.level.getSeaLevel())==Biome.Precipitation.NONE;
        if(!arid&&s.skyOpen) return;
        // Which way is upstream: both ways along the corridor, and the one with more high wet ground wins. Water comes
        // off the high ground, so the high ground IS upstream, and that is an answer the client can actually get.
        int axis=AirSlot.axis(rise);
        var one=new ArrayList<High>();var other=new ArrayList<High>();
        double a=Math.atan2(AirSlot.step(axis)[1],AirSlot.step(axis)[0]);
        double weightOne=look(s,pos,floor,a,one),weightOther=look(s,pos,floor,a+Math.PI,other);
        if(weightOne<=0&&weightOther<=0) return;
        high.addAll(weightOne>=weightOther?one:other);
        // Where the roar comes from: the middle of the ground it is falling on.
        double x=0,y=0,z=0;
        for(var column:high) {x+=column.x();y+=column.top();z+=column.z();}
        sayX=x/high.size();sayY=y/high.size()+6;sayZ=z/high.size();
    }

    /** The high open ground taking rain in a fan about {@code about}, and how much of it there is. */
    private double look(Air.State s,BlockPos.MutableBlockPos pos,int floor,double about,List<High> into) {
        double weight=0;
        var random=s.random;
        for(int i=0;i<SAMPLES;i++) {
            double angle=about+(i/(SAMPLES-1.0)-.5)*2*FAN;
            double range=CATCH_NEAR+(CATCH_FAR-CATCH_NEAR)*random.nextDouble();
            int x=(int)Math.round(s.x+Math.cos(angle)*range),z=(int)Math.round(s.z+Math.sin(angle)*range);
            if(!PrecipitationPass.loadedColumn(s.level,x,z)) continue;
            int top=s.top(x,z);
            double over=top-floor;
            if(over<RISE) continue;                               // not the high ground the water comes off
            if(!AtmosphereSky.rainImpact(s,pos.set(x,top+1,z),false)) continue;
            into.add(new High(x+.5,top,z+.5,over));
            weight+=over;
        }
        return weight;
    }

    @Override public void emit(Air.State s,double share) {
        if(high.isEmpty()||share<=0) return;
        int count=Air.count(s,share);
        var random=s.random;
        for(int i=0;i<count;i++) {
            var column=high.get(random.nextInt(high.size()));
            // A tenth of it is the cloud the rain is falling out of, standing over the catchment: from the floor that
            // grey strip at the top of the slot is the first thing a player sees.
            boolean cloud=random.nextFloat()<.12F;
            double x=column.x()+(random.nextDouble()-.5)*14,z=column.z()+(random.nextDouble()-.5)*14;
            // The fan extends seven blocks to either side of a surveyed high point.
            int bx=(int)Math.floor(x),bz=(int)Math.floor(z);
            if(!PrecipitationPass.loadedColumn(s.level,bx,bz)
                    ||!AtmosphereSky.rainImpact(s,s.scratch.set(bx,s.top(bx,bz)+1,bz),false)) continue;
            if(cloud) {
                double y=column.top()+CLOUD*(.8+.4*random.nextDouble());
                if(!Air.inSight(s,x,y,z)) continue;
                Air.draw(s,AtmosphereContent.FOG,x,y,z,s.windX*4,.5+.4*strength,s.windZ*4);
                continue;
            }
            double up=Math.pow(random.nextDouble(),.6);
            double y=column.top()+1.5+CLOUD*up;
            // Trailing downwind the further it has fallen, so the curtain leans the way R367's does.
            x+=s.windX*(1-up)*CLOUD*1.8;z+=s.windZ*(1-up)*CLOUD*1.8;
            if(!Air.inSight(s,x,y,z)) continue;
            Air.draw(s,AtmosphereContent.RAIN_STREAK,x,y,z,
                    s.windX*8+(random.nextDouble()-.5)*.05,-.44-random.nextDouble()*.22,
                    s.windZ*8+(random.nextDouble()-.5)*.05);
        }
    }

    /** The roar of rain on the catchment, heard up the canyon.
     *
     *  It is a LOOP and not a one-shot, for the reason {@link WaterVoice} gives: a roar played as repeated one-shots
     *  pulses and is heard to repeat within seconds, and the whole content of this warning is that it GROWS. The voice
     *  ramps toward whatever it was last asked for, so the storm building over the plateau is a sound that comes up
     *  under the player rather than one that switches on, and a storm passing off is one that dies away.
     *
     *  It stands at the middle of the ground the rain is falling on, so it comes from up the canyon and a player can
     *  tell which way that is. Outside the particle budget, as every voice in this lane is. */
    @Override public void voice(Air.State s) {
        if(s.underwater||s.rain<=START||high.isEmpty()||strength<=0||!wetGround(s)) {stop();return;}
        if(voice==null||voice.gone()||voice.stalled(s.time)) {
            if(voice!=null) voice.retire();
            voice=new WaterVoice(AtmosphereContent.sound("water.catchment.rain").value(),sayX,sayY,sayZ,PITCH,s.random);
            voice.start(s.time);
        }
        voice.want(sayX,sayY,sayZ,(float)(ROAR*strength),PITCH);
    }

    // Voice runs before the next survey. A cached dry ridge must not sustain the roar.
    private boolean wetGround(Air.State s) {
        for(var column:high) {
            int x=(int)Math.floor(column.x()),z=(int)Math.floor(column.z());
            if(PrecipitationPass.loadedColumn(s.level,x,z)
                    &&AtmosphereSky.rainImpact(s,s.scratch.set(x,column.top()+1,z),false)) return true;
        }
        return false;
    }

    private void stop() {
        high.clear();strength=0;
        // The voice is kept, so the next storm takes it back up rather than starting another beside it.
        if(voice!=null) voice.hold();
    }
}
