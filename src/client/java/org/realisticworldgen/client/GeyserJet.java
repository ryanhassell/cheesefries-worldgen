package org.realisticworldgen.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.fabric.GeyserContent;
import org.realisticworldgen.fabric.WorldgenContent;
import org.realisticworldgen.planet.Geysers;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/** R222, R231. The jet: the column of water an erupting geyser throws, drawn EVERY TICK while it is up.
 *
 *  Why this is not in the block's animateTick, where the quiet steaming is. The client visits a given block through
 *  animateTick about once in fifty ticks, which is fine for a campfire's puff and useless for a jet: an eruption lasting
 *  two and a half to seven and a half seconds would have been drawn once or twice and read as two puffs, not a standing
 *  column. A column has to be fed continuously or it is not a column.
 *
 *  So this finds the vents instead of waiting to be visited, and it costs almost nothing to do so: once a second it asks
 *  whether a geyser basin or a hot spring cluster is anywhere near the player ({@link #RADIUS}); only while one is, and
 *  only every {@link #SCAN} ticks, does it sweep that disc's surface columns for vent blocks, which is a heightmap read
 *  and a block read each, about forty a tick spread over the sweep; and it then drives at most {@link #VENTS} of them.
 *  When no basin is near, it does one biome read a second and nothing else. Nothing is spawned for a vent that is quiet,
 *  and the server is not involved in any of it: the cycle is {@link Geysers}, a pure function of position and time, so
 *  every client draws the same eruption at the same moment without a packet.
 *
 *  THE SHAPE IS THE BALLISTICS. Each tick the throat throws drops ({@link GeyserContent#GEYSER_SPRAY}) at the speed the
 *  plume's current height implies, sqrt(2gh) with the gravity the particle really gets, in a dense narrow core and a
 *  thinner skirt thrown wider; gravity does everything else. The column stands because drops leave faster than the ones
 *  above them fall; it widens and slows with height because every drop is decelerating; drops arc out and land on the
 *  sinter; and when {@link Geysers#plume} tails off at the end of the eruption the column collapses from the bottom up
 *  on its own. Steam is torn off the top of it and drifts, splashes ring the foot, and it roars. */
final class GeyserJet {
    private GeyserJet() {}
    /** How far a vent is looked for and driven, how often the sweep is redone, and the most vents driven at once. */
    static final int RADIUS=26,SCAN=40,GATE=20,VENTS=12;
    /** Drops thrown a tick at the least and at the most, and the wisps of steam torn off the top. At four to eleven the
     *  column read as a thin scatter of specks; a jet is water in quantity, and a drop lives about two seconds, so these
     *  keep four hundred to a thousand in the air over a throat while it is up. Nothing else erupts at the same moment
     *  often: a vent is quiet nineteen twentieths of the time. */
    static final int DROPS_MIN=10,DROPS_MAX=26,WISPS=2;
    private static int gate,sweep;
    private static boolean active;
    private static final List<BlockPos> vents=new ArrayList<>();
    private static WeakReference<ClientLevel> surveyed=new WeakReference<>(null);
    private static long lastTick=Long.MIN_VALUE;

    static void tick(ClientLevel level) {
        var player=Minecraft.getInstance().player;
        if(player==null||player.level()!=level) {vents.clear();gate=sweep=0;return;}
        long time=level.getGameTime();
        if(surveyed.get()!=level||time<lastTick) {
            surveyed=new WeakReference<>(level);
            vents.clear();gate=sweep=0;
        }
        lastTick=time;
        var random=level.getRandom();
        int px=player.getBlockX(),py=player.getBlockY(),pz=player.getBlockZ();
        var pos=new BlockPos.MutableBlockPos();
        if(--gate<=0) {
            gate=GATE;active=false;
            for(int dz=-1;dz<=1&&!active;dz++) for(int dx=-1;dx<=1&&!active;dx++) {
                pos.set(px+dx*RADIUS,py,pz+dz*RADIUS);
                if(!level.hasChunkAt(pos))continue;
                var biome=level.getBiome(pos);
                active=biome.is(GeyserContent.GEYSER_BASINS_BIOME)||biome.is(WorldgenContent.HOT_SPRINGS_BIOME);
            }
            if(!active) {vents.clear();sweep=0;}
        }
        if(!active) return;
        if(--sweep<=0) {
            sweep=SCAN;vents.clear();
            for(int dz=-RADIUS;dz<=RADIUS&&vents.size()<VENTS;dz++) for(int dx=-RADIUS;dx<=RADIUS&&vents.size()<VENTS;dx++) {
                if(dx*dx+dz*dz>RADIUS*RADIUS) continue;
                int x=px+dx,z=pz+dz;
                if(!level.hasChunk(x>>4,z>>4))continue;
                // R399: past the canopy, so a pool with a branch over it is still a pool.
                int surface=org.realisticworldgen.fabric.Heights.top(level,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);
                if(level.getBlockState(pos.set(x,surface,z)).is(GeyserContent.GEYSER_VENT)) vents.add(new BlockPos(x,surface,z));
            }
        }
        drive(vents,time,vent->level.hasChunkAt(vent)&&level.getBlockState(vent).is(GeyserContent.GEYSER_VENT),
                (vent,tall)->{
                    double height=Math.min(tall,headroom(level,pos,vent));
                    if(height>=1)throwWater(level,random,vent,height);
                });
    }

    interface Jet {void emit(BlockPos vent,double height);}

    /** A scan is good for 40 ticks. A removed or unloaded throat cannot drive
     *  another spray, splash or sound while we wait for the next scan. */
    static void drive(List<BlockPos> vents,long time,Predicate<BlockPos> present,Jet jet) {
        for(var it=vents.iterator();it.hasNext();) {
            var vent=it.next();
            double through=Geysers.erupting(vent.getX(),vent.getY(),vent.getZ(),time);
            if(through<0) continue;
            if(!present.test(vent)){it.remove();continue;}
            jet.emit(vent,Geysers.plume(vent.getX(),vent.getY(),vent.getZ(),through));
        }
    }
    /** One tick of one throat. */
    static void throwWater(ClientLevel level,RandomSource random,BlockPos vent,double tall) {
        int x=vent.getX(),y=vent.getY(),z=vent.getZ();
        var sprayWind=PlumeWind.velocity(level,.30);var steamWind=PlumeWind.velocity(level,1.20);
        double speed=Math.sqrt(2*Geysers.DROP_GRAVITY*tall);
        int drops=DROPS_MIN+(int)((DROPS_MAX-DROPS_MIN)*Math.min(1,tall/Geysers.PLUME_MAX));
        for(int i=0;i<drops;i++) {
            // A dense narrow core and a thinner skirt thrown wider and slower: a jet is not a cylinder.
            boolean core=random.nextFloat()<.62F;
            double spread=core?.05+random.nextDouble()*.06:.10+random.nextDouble()*.22;
            double up=speed*(core?.82+random.nextDouble()*.30:.42+random.nextDouble()*.46);
            double angle=random.nextDouble()*Math.PI*2;
            level.addParticle(GeyserContent.GEYSER_SPRAY,x+.5+(random.nextDouble()-.5)*.55,y+1.05+random.nextDouble()*.35,
                    z+.5+(random.nextDouble()-.5)*.55,Math.cos(angle)*spread*up+sprayWind.x(),up,Math.sin(angle)*spread*up+sprayWind.z());
        }
        // Steam torn off the column where the water is thinnest, and drifting off it as it cools.
        for(int i=0;i<WISPS;i++) {
            double up=tall*(.45+.55*random.nextDouble());
            level.addParticle(WorldgenContent.SPRING_STEAM,x+.5+(random.nextDouble()-.5)*(1+up*.18),y+1+up,
                    z+.5+(random.nextDouble()-.5)*(1+up*.18),steamWind.x(),.05+random.nextDouble()*.05,steamWind.z());
        }
        // Splashes where the water is coming back down onto the sinter round the throat.
        if(random.nextInt(2)==0)
            level.addParticle(ParticleTypes.SPLASH,x+.5+(random.nextDouble()-.5)*4,y+1.05+random.nextDouble()*.4,
                    z+.5+(random.nextDouble()-.5)*4,(random.nextDouble()-.5)*.1,.03,(random.nextDouble()-.5)*.1);
        // Loud close to: the roar of the throat, and the hiss of water falling back on hot rock.
        if(random.nextInt(9)==0) level.playLocalSound(x+.5,y+1,z+.5,SoundEvents.LAVA_EXTINGUISH,SoundSource.BLOCKS,
                .9F+random.nextFloat()*.4F,1F+random.nextFloat()*.4F,false);
        if(random.nextInt(17)==0) level.playLocalSound(x+.5,y+1,z+.5,SoundEvents.WEATHER_RAIN_ABOVE,SoundSource.BLOCKS,
                .6F+random.nextFloat()*.3F,.6F+random.nextFloat()*.2F,false);
    }
    /** Blocks of open air over the orifice: a vent under a ledge throws no higher than the rock above it. */
    private static double headroom(ClientLevel level,BlockPos.MutableBlockPos pos,BlockPos vent) {
        int open=0;
        while(open<24&&level.getBlockState(pos.set(vent.getX(),vent.getY()+1+open,vent.getZ())).isAir()) open++;
        return open;
    }
}
