package org.realisticworldgen.client;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.fabric.AtmosphereContent;
import org.realisticworldgen.fabric.RainPuddlePolicy;
import org.realisticworldgen.fabric.RockContent;
import java.util.ArrayList;
import java.util.List;
import org.realisticworldgen.planet.CanopyInterception;

/** R374. Water goes on happening after the weather stops.
 *
 *  Minecraft's rain is a switch: it is raining, then it is not, and the world is identical either way half a second
 *  later. What really happens is that the water is still there and still moving for a long time afterwards, and three
 *  things follow from that.
 *
 *  THE WOOD GOES ON DRIPPING. Leaves and overhangs hold water, so for {@link AirStorm#WET} ticks after the rain stops
 *  they let it go: drips fall from the underside of anything with sky above it and air below, thickest at first and
 *  thinning away. The ground under a canopy stays wet longer than the open for the same reason, which is why the drips
 *  are found under ROOFS rather than in clearings. The rate is {@link AirStorm#drying}, which is a HALF-LIFE and not a
 *  ramp -- R374 asks for a rate that decays rather than stopping, and the long thin tail of a half-life is the drip a
 *  player hears under one tree ten minutes after the sky cleared, which a ramp to zero can never produce.
 *
 *  AND IT IS HEARD. R374 says so in as many words, and it is the half that carries furthest: a wood after rain is not
 *  quiet, it is the loudest a wood ever is, and a player inside one who can see the sky is blue hears it going on. The
 *  voice answers what is actually holding the water, because the two sound nothing alike -- water off leaves lands in
 *  leaf litter, soft and blunt and everywhere at once, and water off rock lands in rock, sharp and ringing and in one
 *  place. Both are synthesised here like every other sound the mod ships.
 *
 *  IT GATHERS IN HOLLOWS. During a visible downpour, runoff splashes in exposed dips. Only the canopy and roof
 *  drips keep a drying history.
 *
 *  THE RAIN LANDS DIFFERENTLY. While it is falling, a drop does different things depending on what it hits: a RING
 *  spreading on water, a BOUNCE off stone, and next to nothing on sand, which takes the drop without a sound. That is
 *  three lines of code and it is the difference between a world where rain is a screen effect and one where it is water
 *  arriving somewhere.
 *
 *  FISH RISE. At dusk on calm water, rings appear where fish are taking insects off the surface -- which is both the most
 *  atmospheric thing still water does and, as R374 says, a thing that tells a player where the fish are. It needs the
 *  water flat, so it does not happen in a storm, and it needs the hour, so it does not happen at noon. */
final class AfterRain implements AirEffect {
    static final int RADIUS=22,PROBES=16,GATE=10;
    /** How long the wood goes on dripping after the rain stops. {@link AirStorm}'s, because the curve that gets it
     *  there is checked offline and the horizon and the curve must be one thing. */
    static final int WET=AirStorm.WET;
    /** The hours fish rise in: the last of the light, and the first of it. */
    static final int DUSK_FROM=11200,DUSK_TO=13600,DAWN_FROM=22400,DAWN_TO=24000;
    /** Ticks between one drip heard and the next, at the wettest. */
    static final int VOICE=190;

    /** What a column offers: a roof that drips, a surface the rain is landing on, flat water a fish can rise in, or a
     *  hollow the water has run into. */
    private record Spot(double x,double y,double z,byte kind) {}
    static final byte DRIP=0,LAND=1,RISE=2,POOL=3,DRIP_STONE=4,THROUGHFALL=5;

    private final List<Spot> spots=new ArrayList<>();
    private final Air.SurveyClock clock=new Air.SurveyClock();
    private int gate;
    private long wetUntil;
    private long said;
    private double dripping,landing,rising,canopyWater,canopyCover,throughfall;
    private boolean pooling;
    /** Identity fence keeps canopy water from following a player between dimensions. */
    private net.minecraft.client.multiplayer.ClientLevel sampledLevel;

    @Override public String name() {return "after the rain";}
    @Override public double cap() {return 34;}

    // Voices run before the particle survey and can otherwise play a drip from the old canopy.
    private void beginTick(Air.State s) {
        if(clock.changed(s)||sampledLevel!=s.level) {
            sampledLevel=s.level;
            wetUntil=s.time;said=s.time-VOICE;
            dripping=landing=rising=canopyWater=canopyCover=throughfall=0;
            pooling=false;
            spots.clear();gate=0;
        }
    }

    static double landingRain(Air.State s) {
        return s.localWeather&&!AtmosphereView.rainVisible(s.level)?0:s.rain;
    }

    // Visible landing rain includes travel suppression. The puddle threshold uses the raw camera
    // intensities, before the display remap. A held or pre-sleep storm cannot feed a new pool.
    static boolean poolRain(Air.State s,double landing) {
        if(!(landing>0)) return false;
        if(!s.localWeather) return RainPuddlePolicy.forms(landing,0,true,true,true);
        var now=AtmosphereView.player();
        // The sky may extrapolate for up to 1,200 ticks before holding. Like RainPuddleService,
        // require two frames bracketing the weather clock before splashing in hollows.
        var a=now.frameA();var b=now.frameB();
        return a!=null&&b!=null&&a.sourceId()==b.sourceId()&&a.tick()<b.tick()
                &&a.tick()<=now.weatherTick()&&now.weatherTick()<=b.tick()
                &&!now.holding()&&now.jumpBlend()==0&&AtmosphereView.localPrecipitation(s)
                &&RainPuddlePolicy.forms(now.camera().rain(),now.camera().snow(),true,true,true);
    }

    @Override public double want(Air.State s) {
        beginTick(s);
        if(s.rain>.4F) wetUntil=s.time+WET;
        if(s.underwater) {spots.clear();return 0;}
        // A half-life on how long ago the rain stopped, not a ramp to a deadline. See AirStorm.drying.
        double elapsed=WET-(wetUntil-s.time);
        dripping=s.time<wetUntil?AirStorm.drying(elapsed):0;
        // Suppress direct impacts with the streaks. Stored canopy water and drying keep their own history.
        landing=landingRain(s);
        pooling=poolRain(s,landing);
        var canopy=CanopyInterception.step(canopyWater,s.rain,canopyCover);
        canopyWater=canopy.storage();throughfall=canopy.throughfall();
        // A rise wants the last of the light or the first of it, and water that is not being beaten by weather.
        boolean hour=(s.timeOfDay>=DUSK_FROM&&s.timeOfDay<=DUSK_TO)||(s.timeOfDay>=DAWN_FROM&&s.timeOfDay<DAWN_TO);
        rising=hour&&s.rain<.15F&&s.wind<AirWind.CALM*1.8?1:0;
        if(dripping+landing+rising+throughfall<=0&&s.rain<=.04F) {spots.clear();return 0;}
        if(--gate<=0) {gate=GATE;survey(s);}
        if(spots.isEmpty()) return 0;
        double want=0;
        for(var spot:spots) want+=weight(s,spot);
        return want;
    }
    private double weight(Air.State s,Spot spot) {
        double near=Air.fade(s.distance(spot.x,spot.y,spot.z),10,RADIUS+10);
        return near*switch(spot.kind) {
            case DRIP,DRIP_STONE->2.2*dripping;
            case THROUGHFALL->2.8*throughfall;
            case LAND->3.0*landing;
            case RISE->.55*rising;
            // A cached hollow loses its entire bid on the first tick below the downpour threshold.
            case POOL->pooling?1.1:0;
            default->0;
        };
    }

    private void survey(Air.State s) {
        spots.clear();
        int sampled=0,leaves=0;
        var random=s.random;var pos=new BlockPos.MutableBlockPos();
        int px=s.player.getBlockX(),py=s.player.getBlockY(),pz=s.player.getBlockZ();
        for(int i=0;i<PROBES;i++) {
            int x=px+random.nextInt(2*RADIUS+1)-RADIUS,z=pz+random.nextInt(2*RADIUS+1)-RADIUS;
            if(!s.level.hasChunkAt(pos.set(x,py,z))||!PrecipitationPass.loadedColumn(s.level,x,z)) continue;
            sampled++;
            // R399. Past the canopy, and the height is the fluid's own top face rather than a guess at it. A pond in a
            // wood was invisible to this before, because the heightmap answered with the leaves over it.
            int top=s.top(x,z);
            var surface=s.level.getBlockState(pos.set(x,top,z));
            double water=s.waterSurface(x,z);
            int blockingTop=org.realisticworldgen.fabric.Heights.top(s.level,Heightmap.Types.MOTION_BLOCKING,x,z);
            pos.set(x,top+1,z);
            boolean surfaceRain=landing>0&&blockingTop<=top&&AtmosphereSky.rainImpact(s,pos,false);
            if(water!=Air.DRY) {
                if(surfaceRain) spots.add(new Spot(x+.5,water,z+.5,LAND));
                // A rise is only worth drawing on water the player can see the surface of.
                if(rising>0&&surface.getFluidState().isSource()) spots.add(new Spot(x+.5,water,z+.5,RISE));
                continue;
            }
            if(surfaceRain&&bounces(surface))
                spots.add(new Spot(x+.5,top+1.02,z+.5,LAND));
            if(pooling&&surfaceRain&&hollow(s,x,z,top)&&AtmosphereSky.rainImpact(s,pos,true))
                spots.add(new Spot(x+.5,top+1.02,z+.5,POOL));
            // A roof to drip off: something over the player with sky above it and air under it. Leaves hold the most,
            // which is why a wood goes on raining after the sky has stopped.
            if(dripping>0||landing>0||canopyWater>0) {
                for(int up=1;up<12;up++) {
                    int y=py+up;
                    // R399: the canopy IS what drips, so this one read deliberately keeps the leaves in.
                    if(y>org.realisticworldgen.fabric.Heights.free(s.level,Heightmap.Types.MOTION_BLOCKING,x,z)) break;
                    var overhead=s.level.getBlockState(pos.set(x,y,z));
                    if(overhead.isAir()) continue;
                    if(!s.level.getBlockState(pos.set(x,y-1,z)).isAir()) break;
                    byte kind=dripKind(overhead);
                    if(kind==THROUGHFALL) {
                        leaves++;
                        if(throughfall>0) spots.add(new Spot(x+.5,y-.05,z+.5,kind));
                    } else if(kind>=0) spots.add(new Spot(x+.5,y-.05,z+.5,kind));
                    break;
                }
            }
        }
        canopyCover=sampled==0?0:leaves/(double)sampled;
        if(canopyCover==0) canopyWater=0;
    }

    private static byte dripKind(BlockState overhead) {
        if(overhead.is(BlockTags.LEAVES)) return THROUGHFALL;
        if(overhead.is(BlockTags.BASE_STONE_OVERWORLD)||overhead.is(RockContent.GRAVELS_TAG)) return DRIP_STONE;
        if(overhead.is(BlockTags.LOGS)||overhead.is(BlockTags.PLANKS)) return DRIP;
        return -1;
    }

    // The survey lasts ten ticks. Water can outlast the rain, but a new drop needs
    // its support and an air gap. The cached point sits .05 below the support.
    private static boolean attached(Air.State s,Spot spot) {
        var gap=s.scratch.set(spot.x,spot.y,spot.z);
        return PrecipitationPass.loadedColumn(s.level,gap.getX(),gap.getZ())
                &&s.level.getBlockState(gap).isAir()
                &&dripKind(s.level.getBlockState(gap.setY(gap.getY()+1)))==spot.kind;
    }

    /** R374. Whether this column is a hollow: every one of its four neighbours stands higher than it does.
     *
     *  R399: every read is {@link Air.State#top}, which counts fluids and blocks that stop motion and NOT leaves, so
     *  a dip in the forest floor reads as a dip and a thin place in a canopy over a ridge does not read as one. */
    static boolean hollow(Air.State s,int x,int z,int top) {
        return s.top(x+1,z)>top&&s.top(x-1,z)>top&&s.top(x,z+1)>top&&s.top(x,z-1)>top;
    }

    /** Whether a drop bounces off this, Stone throws a splash back; sand does nothing at all, which
     *  is why a desert in the rain is quiet. */
    static boolean bounces(BlockState state) {
        if(state.is(BlockTags.SAND)||state.is(Footfalls.SANDS)||state.is(Blocks.GRAVEL)||state.is(RockContent.GRAVELS_TAG)
                ||state.is(Blocks.DIRT)||state.is(Blocks.COARSE_DIRT)||state.is(Blocks.PODZOL)) return false;
        return state.is(BlockTags.BASE_STONE_OVERWORLD)||state.is(BlockTags.STONE_BRICKS)||state.is(Blocks.STONE)
                ||state.is(Blocks.DEEPSLATE)||state.is(Blocks.TUFF)||state.is(Blocks.CALCITE)||state.is(Blocks.OBSIDIAN)
                ||state.is(Blocks.SMOOTH_BASALT)||state.is(Blocks.BASALT)||state.is(BlockTags.PLANKS)
                ||state.is(BlockTags.LOGS)||state.is(Blocks.ICE)||state.is(Blocks.PACKED_ICE);
    }

    /** R374. The wood heard going on dripping, which the requirement asks for by name.
     *
     *  It is raised at a spot that is really there and really dripping, so it comes from where the water is rather
     *  than from the player's own head; it thins with the same half-life the drips do, so what a player hears is a
     *  wood emptying rather than a loop; and it goes through {@link Air#speakWeather}, which holds it on the weather
     *  gate of its own (six ticks), so it never waits for or stacks with the ambient voices. Saturated leaves may speak
     *  during local rain because the canopy has intercepted the overhead streaks; their lower volume keeps this behind
     *  the weather itself. */
    @Override public void voice(Air.State s) {
        beginTick(s);
        double audible=Math.max(dripping,throughfall);
        if(audible<=.02||s.underwater||spots.isEmpty()) return;
        if(s.time>=said&&s.time-said<VOICE) return;
        // Thinner as it dries: at the tail a player hears one every half a minute, which is the whole point of a tail.
        if(s.random.nextDouble()>audible*.5) {said=s.time;return;}
        for(int i=0;i<4;i++) {
            var spot=spots.get(s.random.nextInt(spots.size()));
            if(spot.kind!=DRIP&&spot.kind!=DRIP_STONE&&spot.kind!=THROUGHFALL) continue;
            if(!attached(s,spot)) return;
            if(Air.speakWeather(s,spot.kind==DRIP_STONE?"weather.drip.stone":"weather.drip.canopy",
                    spot.x,spot.y,spot.z,(float)(.20+.28*audible),.92F+s.random.nextFloat()*.18F)) said=s.time;
            return;
        }
    }

    @Override public void emit(Air.State s,double share) {
        if(spots.isEmpty()||share<=0) return;
        double total=0;
        for(var spot:spots) total+=weight(s,spot);
        if(total<=0) return;
        var random=s.random;
        for(var spot:spots) {
            if(spot.kind==POOL&&!pooling) continue;
            int count=Air.count(s,share*weight(s,spot)/total);
            if(count>0&&(spot.kind==DRIP||spot.kind==DRIP_STONE||spot.kind==THROUGHFALL)&&!attached(s,spot)) continue;
            // The spot can outlive a weather bucket, an opening in the roof or even a chunk.
            // The jitter stays within this block. Stored drips and fish rises have their own clocks.
            if(count>0&&(spot.kind==LAND||spot.kind==POOL)) {
                int x=(int)Math.floor(spot.x),z=(int)Math.floor(spot.z);
                if(!PrecipitationPass.loadedColumn(s.level,x,z)) continue;
                int top=s.top(x,z);
                if(spot.y<top||spot.y>top+1.02) continue;
                var at=s.scratch.set(x,top+1,z);
                if(!AtmosphereSky.rainImpact(s,at,spot.kind==POOL)) continue;
                if(spot.kind==LAND&&s.localWeather&&!AtmosphereSky.liquidLanding(at)) continue;
            }
            for(int i=0;i<count;i++) {
                double x=spot.x+(random.nextDouble()-.5)*.8,z=spot.z+(random.nextDouble()-.5)*.8;
                if(!Air.inSight(s,x,spot.y,z)) continue;
                switch(spot.kind) {
                    // Off the underside, straight down, as a drop of water does.
                    case DRIP,DRIP_STONE,THROUGHFALL->Air.draw(s,ParticleTypes.DRIPPING_WATER,x,spot.y,z,0,0,0);
                    // R374. Water standing in a hollow. If the hollow has actually filled -- which in a world of
                    // blocks means the block in it is water -- it gets the ring a surface gets; if it has not, it
                    // gets the splash of water still arriving in it off the ground round about. R399: which of the
                    // two it is is asked of the BLOCK, at the water's own top face, every time.
                    case POOL->{
                        double water=s.waterSurface((int)Math.floor(x),(int)Math.floor(z));
                        if(water!=Air.DRY) Air.draw(s,AtmosphereContent.RIPPLE,x,water,z,0,.3+.3*random.nextDouble(),0);
                        else Air.draw(s,ParticleTypes.SPLASH,x,spot.y,z,(random.nextDouble()-.5)*.06,
                                .05+.05*random.nextDouble(),(random.nextDouble()-.5)*.06);
                    }
                    // A ring on water, a bounce off stone. Which of the two the spot is was decided by the block.
                    case LAND->{
                        if(s.level.getFluidState(s.scratch.set((int)Math.floor(x),(int)Math.floor(spot.y),(int)Math.floor(z)))
                                .is(FluidTags.WATER))
                            Air.draw(s,AtmosphereContent.RIPPLE,x,spot.y,z,0,.25+.2*s.rain,0);
                        else Air.draw(s,ParticleTypes.SPLASH,x,spot.y,z,
                                (random.nextDouble()-.5)*.12,.08+.10*random.nextDouble(),(random.nextDouble()-.5)*.12);
                    }
                    // A fish taking something off the surface: a bigger, slower ring, and nothing above it.
                    case RISE->Air.draw(s,AtmosphereContent.RIPPLE,x,spot.y,z,0,.55+.4*random.nextDouble(),0);
                    default->{}
                }
            }
        }
    }
}
