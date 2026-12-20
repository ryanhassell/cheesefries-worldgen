package org.realisticworldgen.client;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.fabric.AtmosphereContent;
import org.realisticworldgen.fabric.WorldgenContent;
import java.util.ArrayList;
import java.util.List;
import org.realisticworldgen.planet.PlantWeatherResponse;

/** R369. Air with things living in it: pollen, seed fluff, and midges.
 *
 *  Three effects in one class, because they are decided by the same questions -- what is growing here, what time of
 *  year it is, what hour it is, and whether it is warm, dry and still -- and answering those once for a column and then
 *  handing the answer to whichever of them it fits is the difference between one survey a second and three.
 *
 *  POLLEN comes off blossom in SPRING, by day, and goes with the wind, so a wood in May stands in a haze that thins
 *  downwind of it rather than sitting evenly over it. It is born through the AIR OF THE WOOD, between the floor and the
 *  canopy, rather than on top of the leaves twenty blocks over a player's head where nobody walking under them could
 *  ever see it, and a flowering tree or a meadow flower gives more of it than a plain leaf does. Meadow flowers used to
 *  give none at all: a flower does not stop motion, so the heightmap this read stops under it, at the grass.
 *
 *  SEED FLUFF comes off open grass and the bogs' cotton grass in SUMMER, by day: the same drift with more air in it.
 *
 *  MIDGES ARE A SWARM, and a swarm is ONE THING. The version this replaced scattered specks over still water at dusk,
 *  each darting round the point it was born at, which is N particles and not a swarm: nothing held them together and
 *  nothing moved them together. A real swarm is a body of insects keeping station over a MARKER -- a patch of still
 *  water, the sheltered air on the lee side of a tree -- and the body itself is what moves: it rises and sinks as a
 *  whole, sways, leans with a breath of wind, and parts round a player walking through it and closes again. So each
 *  swarm here is a {@link Swarm} with a centre that does all of that, and every midge in it is born at a STATION inside
 *  the body and pulled back to that station as the body moves ({@link SwarmParticle}). A hundred specks following one
 *  centre read as one body; a hundred specks each following their own birthplace never did.
 *
 *  AND WIND TAKES IT APART. A swarm holds only in still air, which is why midges are a dusk thing on a calm evening and
 *  why they gather in the lee of trees: {@link Swarm#hold} falls as the wind rises -- twice as slowly in the lee -- and
 *  what the body no longer holds the wind carries off, so a breeze getting up is seen dispersing a swarm rather than
 *  switching it off. No midge is added to a swarm that is coming apart.
 *
 *  At most {@link #SWARMS} swarms at once, each kept at about forty midges by {@link #SWARM_RATE} a tick. Fireflies were
 *  here once and were cut from play as too many particles; nothing of that kind comes back.
 *
 *  All of it is gone in cold, in rain and at the wrong hour, which falls out of the conditions rather than being checked
 *  separately. The survey is {@link #PROBES} columns a second; nothing is scanned per tick. */
final class LivingAir implements AirEffect {
    static final int RADIUS=26,PROBES=14,GATE=20;
    /** Below this biome temperature nothing living is in the air at all. */
    static final float WARM=.45F;
    /** How many swarms may stand round the player at once, how far apart two must be, and how far off one is let go. */
    static final int SWARMS=3,SWARM_APART=10,SWARM_REACH=RADIUS+14;
    /** Midges a tick into one swarm at full strength. One lives three to six seconds, so about forty are in a body. */
    static final double SWARM_RATE=.45;
    /** How long after rain the air counts as damp, in ticks. */
    static final int DAMP=AirStorm.WET;
    /** The shape of a body: how wide and how tall the column of midges stands, in blocks from its centre. */
    static final double BODY_WIDE=.9,BODY_TALL=1.3;

    /** What a column can put into the air. */
    enum Offer {BLOSSOM,MEADOW}
    /** A source of drift: where, how much, and between which heights it is let go. */
    private record Source(Offer offer,double x,double low,double high,double z,double weight) {}

    /** R369. One swarm: a body of midges keeping station over a marker.
     *
     *  Read by every {@link SwarmParticle} in it, every tick, so every midge in the body goes where the body goes. The
     *  slot a swarm lives in is reused, so a midge carries the GENERATION it was born into and lets go of the body the
     *  moment the swarm it belonged to is gone rather than joining whatever took its slot. */
    static final class Swarm {
        /** Where the body is now, and the marker it keeps station over. */
        double x,y,z,markX,markY,markZ;
        /** How strongly the body holds together, 0 to 1: gone in wind. */
        double hold;
        /** How established the swarm is, 0 to 1: it gathers, and it thins away when its hour or its marker is gone. */
        double strength;
        /** The body's own breathing, as a scale on every station in it. */
        double breathe=1;
        /** The wind that carries off what the body lets go of. */
        double windX,windZ;
        double phase;
        boolean live,lee,valid;
        int generation;
    }
    private static final Swarm[] SWARM=new Swarm[SWARMS];
    static {for(int i=0;i<SWARMS;i++) SWARM[i]=new Swarm();}
    /** The swarm in a slot, for the midges in it. */
    static Swarm swarm(int slot) {return slot>=0&&slot<SWARMS?SWARM[slot]:null;}

    private record Marker(double x,double y,double z,boolean lee) {}
    private final List<Source> sources=new ArrayList<>();
    private final List<Marker> markers=new ArrayList<>();
    private final Air.SurveyClock clock=new Air.SurveyClock();
    private int gate;
    private long dampUntil;
    private Object lastLevel;
    private double pollen,fluff,dusk,plantMoisture;

    @Override public String name() {return "living air";}
    @Override public double cap() {return 24;}

    @Override public double want(Air.State s) {
        if(clock.changed(s)||s.level!=lastLevel) {
            lastLevel=s.level;plantMoisture=0;dampUntil=s.time;
            sources.clear();markers.clear();gate=0;
            for(var swarm:SWARM) forget(swarm);
        }
        if(s.rain>.35F) dampUntil=s.time+DAMP;
        boolean alive=!s.underwater&&s.temperature>=WARM&&s.rain<=.25F;
        float warmth=alive?(float)Math.clamp((s.temperature-WARM)/.45,0,1):0;
        // The hours. Dusk is the band where the sky has gone but the light has not.
        dusk=alive&&s.night>.30F&&s.night<.85F?warmth:0;
        float day=alive&&s.night<.35F?1:0;
        var surface=LocalWeatherView.surfaceWetness(s.level);
        // Regional climate remains the fallback; fresh persisted surface and root water can enhance plant hydration.
        plantMoisture=plantHydration(LocalWeatherView.regionalMoisture(s.level),surface);
        var response=PlantWeatherResponse.response(s.season,s.timeOfDay,s.temperature,s.rain,s.wind,plantMoisture);
        pollen=day*response.pollen();
        fluff=day*response.seed()*.8;
        // The swarms are carried every tick whatever the hour, because a swarm that is coming apart is still moving.
        drift(s);
        boolean looking=pollen+fluff>.02||dusk>.02;
        if(!looking) sources.clear();
        else if(--gate<=0) {gate=GATE;survey(s);gather(s);}
        double want=0;
        for(var source:sources) want+=rate(source)*Air.fade(s.distance(source.x,source.high,source.z),12,RADIUS+10);
        for(int i=0;i<SWARMS;i++) want+=swarmWant(s,SWARM[i]);
        return want;
    }

    static double plantHydration(double regional,LocalWeatherView.SurfaceWetness surface){
        if(!Double.isFinite(regional)||regional<0)return 0;
        return Math.max(Math.clamp(regional,0,1),surface==null?0:Math.max(surface.fraction(),surface.rootFraction()));
    }

    private double rate(Source source) {
        return switch(source.offer) {
            case BLOSSOM->1.2*pollen*source.weight;
            case MEADOW->1.5*fluff;
        };
    }
    private double swarmWant(Air.State s,Swarm swarm) {
        if(!swarm.live) return 0;
        // Nothing is added to a body the wind is taking apart.
        return SWARM_RATE*swarm.strength*swarm.hold*Air.fade(s.distance(swarm.x,swarm.y,swarm.z),10,SWARM_REACH);
    }

    /** What is growing, standing or lying in the columns round the player, and where a swarm could keep station. */
    private void survey(Air.State s) {
        sources.clear();markers.clear();
        var random=s.random;var pos=new BlockPos.MutableBlockPos();
        int px=s.player.getBlockX(),pz=s.player.getBlockZ();
        boolean water=false;
        for(int i=0;i<PROBES;i++) {
            int x=px+random.nextInt(2*RADIUS+1)-RADIUS,z=pz+random.nextInt(2*RADIUS+1)-RADIUS;
            if(!s.level.hasChunkAt(pos.set(x,s.player.getBlockY(),z))) continue;
            // R399. TWO tops, and the difference matters. The canopy is where the leaves are; everything else -- water,
            // grass, a flower, the floor of the wood -- is looked for past them, or a wood over a pond hides the pond.
            // R399: the canopy, deliberately, because blossom is on it.
            int canopy=org.realisticworldgen.fabric.Heights.top(s.level,Heightmap.Types.MOTION_BLOCKING,x,z);
            int top=s.top(x,z);
            double surface=s.waterSurface(x,z);
            if(surface!=Air.DRY) {
                // Standing water that is not running: a pond, a reed bed, a bog pool. Midges do not keep station over a
                // river. R399: the marker stands over the water's own surface.
                if(!s.level.getFluidState(pos.set(x,top,z)).isSource()) continue;
                water=true;
                if(s.level.getBlockState(pos.set(x,(int)Math.floor(surface+1.7),z)).isAir())
                    markers.add(new Marker(x+.5,surface+1.7,z+.5,false));
                continue;
            }
            var crown=s.level.getBlockState(pos.set(x,canopy,z));
            boolean leaves=crown.is(BlockTags.LEAVES);
            if(leaves&&canopy>top+2) {
                // A wood. Flowering trees give more pollen than wind-pollinated ones, and all of it is let go into the
                // air between the floor and the crown, which is where a player walking under it is.
                double weight=crown.is(BlockTags.FLOWERS)||crown.is(Blocks.CHERRY_LEAVES)?1:.5;
                if(pollen>0) sources.add(new Source(Offer.BLOSSOM,x+.5,top+1.2,canopy+.8,z+.5,weight));
                continue;
            }
            var ground=s.level.getBlockState(pos.set(x,top,z));
            var above=s.level.getBlockState(pos.set(x,top+1,z));
            // A meadow flower stands over the heightmap, not in it.
            if(above.is(BlockTags.FLOWERS)) {
                if(pollen>0) sources.add(new Source(Offer.BLOSSOM,x+.5,top+1.1,top+2.4,z+.5,1));
                continue;
            }
            boolean grass=above.is(Blocks.SHORT_GRASS)||above.is(Blocks.TALL_GRASS)||above.is(Blocks.FERN)
                    ||ground.is(WorldgenContent.SPHAGNUM_MOSS)||ground.is(WorldgenContent.RED_SPHAGNUM)||ground.is(Blocks.GRASS_BLOCK);
            if(!grass||!WorldgenContent.blocksMotion(ground)) continue;
            if(fluff>0) sources.add(new Source(Offer.MEADOW,x+.5,top+1.0,top+2.6,z+.5,1));
            // The lee of a tree: open ground with a crown standing a few blocks UPWIND of it, so the air here is the
            // sheltered air behind it. Only at the swarming hour, and only in damp air.
            if(dusk>0&&s.level.getBlockState(pos.set(x,top+3,z)).isAir()&&lee(s,pos,x,z,top))
                markers.add(new Marker(x+.5,top+3.2,z+.5,true));
        }
        boolean damp=water||s.time<dampUntil;
        if(!damp) markers.removeIf(Marker::lee);
    }

    /** Whether the air over a column is in the lee of a tree: leaves standing well over it, a few blocks upwind. */
    private static boolean lee(Air.State s,BlockPos.MutableBlockPos pos,int x,int z,int top) {
        double length=Math.hypot(s.windX,s.windZ);
        if(length<1e-9) return false;
        for(int back=2;back<=4;back++) {
            int ux=x-(int)Math.round(s.windX/length*back),uz=z-(int)Math.round(s.windZ/length*back);
            if(!s.level.hasChunkAt(pos.set(ux,top,uz))) continue;
            // R399: the canopy, deliberately -- the crown is the shelter.
            int crown=org.realisticworldgen.fabric.Heights.top(s.level,Heightmap.Types.MOTION_BLOCKING,ux,uz);
            if(crown<top+4) continue;
            if(s.level.getBlockState(pos.set(ux,crown,uz)).is(BlockTags.LEAVES)) return true;
        }
        return false;
    }

    /** A new swarm at a marker, if there is room for one and none is already keeping station near it. One a second at
     *  most, so a bank of midges gathers over a pond rather than appearing on it. */
    private void gather(Air.State s) {
        if(dusk<=.02) return;
        // Every live swarm's marker is checked again, so a pond drained or a tree felled lets its swarm go.
        for(var swarm:SWARM) if(swarm.live) swarm.valid=still(s,swarm.markX,swarm.markY,swarm.markZ,swarm.lee);
        for(var marker:markers) {
            boolean near=false;Swarm free=null;
            for(var swarm:SWARM) {
                if(!swarm.live) {if(free==null) free=swarm;continue;}
                if(Math.abs(swarm.markX-marker.x)<SWARM_APART&&Math.abs(swarm.markZ-marker.z)<SWARM_APART) {near=true;break;}
            }
            if(near||free==null) continue;
            if(hold(s,marker.lee)<.3) continue;
            free.live=true;free.valid=true;free.lee=marker.lee;free.generation++;
            free.markX=free.x=marker.x;free.markY=free.y=marker.y;free.markZ=free.z=marker.z;
            free.hold=hold(s,marker.lee);free.strength=0;free.breathe=1;
            free.phase=s.random.nextDouble()*Math.PI*2;
            return;
        }
    }

    /** Whether a swarm's marker is still what it was: the water still standing, or the crown still upwind. */
    private static boolean still(Air.State s,double x,double y,double z,boolean lee) {
        int bx=(int)Math.floor(x),bz=(int)Math.floor(z);
        if(!lee) return s.wet(bx,bz);
        return lee(s,new BlockPos.MutableBlockPos(),bx,bz,s.top(bx,bz));
    }

    /** How strongly a swarm can hold together in this wind, 0 to 1. */
    private static double hold(Air.State s,boolean lee) {return AirSwarm.hold(s.wind,lee);}

    /** Every swarm, every tick: whether it holds, how established it is, and where its body has moved to. */
    private void drift(Air.State s) {
        for(var swarm:SWARM) {
            if(!swarm.live) continue;
            double want=dusk>.02?hold(s,swarm.lee):0;
            swarm.hold+=(want-swarm.hold)*.05;
            double distance=s.distance(swarm.x,swarm.y,swarm.z);
            boolean keeps=dusk>.02&&swarm.valid&&want>.25&&distance<SWARM_REACH;
            swarm.strength=keeps?Math.min(1,swarm.strength+.02):Math.max(0,swarm.strength-.015);
            if(swarm.strength<=0&&!keeps) {forget(swarm);continue;}
            // The body, moving as one: a slow rise and fall, a sway, a lean down the wind, and a step aside for a
            // player walking into it that closes again behind them.
            double t=s.time*.05;
            double lean=AirSwarm.lean(s.wind,swarm.lee);
            double windLength=Math.hypot(s.windX,s.windZ);
            double leanX=windLength>1e-9?s.windX/windLength*lean:0,leanZ=windLength>1e-9?s.windZ/windLength*lean:0;
            double awayX=swarm.x-s.player.getX(),awayZ=swarm.z-s.player.getZ(),apart=Math.hypot(awayX,awayZ);
            double part=apart>1e-6?AirSwarm.part(apart):0;
            double tx=swarm.markX+AirSwarm.swayX(t,swarm.phase)+leanX+(part>0?awayX/apart*part:0);
            double ty=swarm.markY+AirSwarm.bob(t,swarm.phase);
            double tz=swarm.markZ+AirSwarm.swayZ(t,swarm.phase)+leanZ+(part>0?awayZ/apart*part:0);
            swarm.x+=(tx-swarm.x)*AirSwarm.FOLLOW;swarm.y+=(ty-swarm.y)*AirSwarm.FOLLOW;swarm.z+=(tz-swarm.z)*AirSwarm.FOLLOW;
            swarm.breathe=AirSwarm.breathe(t,swarm.phase);
            swarm.windX=s.windX;swarm.windZ=s.windZ;
        }
    }
    private static void forget(Swarm swarm) {
        if(swarm.live) swarm.generation++;
        swarm.live=false;swarm.strength=0;swarm.hold=0;
    }

    @Override public void emit(Air.State s,double share) {
        if(share<=0) return;
        double total=0;
        for(var source:sources) total+=rate(source)*Air.fade(s.distance(source.x,source.high,source.z),12,RADIUS+10);
        for(var swarm:SWARM) total+=swarmWant(s,swarm);
        if(total<=0) return;
        var random=s.random;
        for(var source:sources) {
            double weight=rate(source)*Air.fade(s.distance(source.x,source.high,source.z),12,RADIUS+10);
            int count=Air.count(s,share*weight/total);
            for(int i=0;i<count;i++) {
                double x=source.x+(random.nextDouble()-.5)*2.2,z=source.z+(random.nextDouble()-.5)*2.2;
                double y=source.low+random.nextDouble()*(source.high-source.low);
                if(!Air.inSight(s,x,y,z)) continue;
                if(!s.level.getBlockState(s.scratch.set((int)Math.floor(x),(int)Math.floor(y),(int)Math.floor(z))).isAir()) continue;
                switch(source.offer) {
                    // Pollen leaves the blossom and goes downwind, so the haze is thick at the tree and thins away from
                    // it without a single line deciding where "downwind" is.
                    case BLOSSOM->Air.draw(s,AtmosphereContent.POLLEN,x,y,z,
                            s.windX*1.4+(random.nextDouble()-.5)*.004,1,s.windZ*1.4+(random.nextDouble()-.5)*.004);
                    case MEADOW->Air.draw(s,AtmosphereContent.SEED_FLUFF,x,y,z,
                            s.windX*1.1+(random.nextDouble()-.5)*.003,.8,s.windZ*1.1+(random.nextDouble()-.5)*.003);
                }
            }
        }
        for(int slot=0;slot<SWARMS;slot++) {
            var swarm=SWARM[slot];
            int count=Air.count(s,share*swarmWant(s,swarm)/total);
            double near=Air.fade(s.distance(swarm.x,swarm.y,swarm.z),10,SWARM_REACH);
            for(int i=0;i<count;i++) {
                // A station inside the body, crowded toward its middle as a swarm is.
                double angle=random.nextDouble()*Math.PI*2,r=BODY_WIDE*Math.pow(random.nextDouble(),.7);
                double up=BODY_TALL*(random.nextDouble()*2-1)*Math.pow(random.nextDouble(),.4);
                double x=swarm.x+Math.cos(angle)*r*swarm.breathe,z=swarm.z+Math.sin(angle)*r*swarm.breathe;
                double y=swarm.y+up*swarm.breathe;
                if(!Air.inSight(s,x,y,z)) continue;
                var at=s.level.getBlockState(s.scratch.set((int)Math.floor(x),(int)Math.floor(y),(int)Math.floor(z)));
                if(!at.isAir()) continue;
                // The slot, how strong the body is here, and the generation: a midge follows ITS swarm and no other.
                Air.draw(s,AtmosphereContent.MIDGE,x,y,z,slot,swarm.strength*near,swarm.generation);
            }
        }
    }
}
