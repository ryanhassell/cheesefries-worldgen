package org.realisticworldgen.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.GeyserBaseParticleOptions;
import net.minecraft.core.particles.GeyserParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.surf.SprayRules;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** R242. Spray and roar at the foot of a waterfall, read from the blocks.
 *
 *  A foot is a pool-surface water source with a run of at least {@link #MIN_DROP} blocks of moving water standing on it:
 *  exactly where falling water meets still water. Nothing else qualifies -- not a strand landing on rock, not a river's
 *  one-block step, not open air -- so every particle is born on the pool's surface under a sheet that is really there,
 *  and a foot the player drains or builds over is dropped the next time the sweep passes it.
 *
 *  Found by a sweep, not by sampling at random: each tick {@link #COLUMNS} columns of a square {@link #RADIUS} blocks
 *  round the player are read in a fixed shuffled order, one heightmap read and one block read for a column that is not a
 *  sheet, so the whole square is covered every two seconds for a bounded cost. Feet within three blocks of each other
 *  are one plunge, so a wide curtain is one source of spray and one voice, not a hundred.
 *  While the player is under a roof, a smaller second cursor checks twenty nearby columns through a sixty-one-block
 *  vertical window. It applies the same fluid-block proof and publishes into the same budgets; this is what lets an
 *  authored subterranean fall be seen without treating a model flag or an arbitrary flowing block as a waterfall.
 *
 *  ITS VOICE IS ITS OWN NOW. This class used to play the potent sulfur geyser's eruption sounds at a plunge, which is
 *  what R242 asked for before the mod could author a sound at all. It no longer does: {@link WaterVoices} plays a
 *  waterfall's own synthesised voice, chosen and mixed by the very drop, breadth and hearing radius worked out here and
 *  published through {@link #voices()}. What is left below is the spray.
 *
 *  What a plunge throws, all vanilla: the potent sulfur geyser's own particles -- its white base billows
 *  ({@code geyser_base}), its bursting puffs ({@code geyser_poof}) and, under a tall fall, a short plume of spray
 *  ({@code geyser_plume}, five blocks, the smallest the geyser draws) -- and water {@code splash} droplets, all scaled
 *  with the fall's height and the width of its curtain and capped at {@link #BUDGET} particles a tick in all. And its
 *  sound: the geyser's continuous eruption loop ({@code block.potent_sulfur.geyser_continuous_eruption_active}), played
 *  at the plunge's centre on the geyser's own forty-tick cadence with a low water crash between, louder and deeper for a
 *  bigger fall, on the block channel, falling off with distance like any block sound (16 to 32 blocks), from the nearest
 *  {@link #VOICES} plunges only, so a gorge full of falls never adds up to a roar heard across the map.
 *
 *  A frozen fall (R214, {@code FrozenFalls}) is silent and still by the same rule, with nothing added here: its curtain is
 *  ice and its pool is capped with ice or snow, so no column's top is moving water standing on a pool and the sweep finds no
 *  foot. The frozen report replays this rule on the laid blocks and finds none at any frozen fall. */
final class WaterfallSpray {
    private WaterfallSpray() {}
    static final int RADIUS=40,COLUMNS=180,MIN_DROP=SprayRules.MIN_DROP,BUDGET=60,VOICES=3,CLUSTER_EVERY=20;
    /** A smaller bounded volume sweep used only while the player is below the surface. It reuses the same foot,
     * clustering, particle and voice budgets as the surface sweep; these are discovery reads, not extra effects. */
    static final int UNDERGROUND_RADIUS=28,UNDERGROUND_COLUMNS=20,UNDERGROUND_BELOW=28,UNDERGROUND_ABOVE=32;
    // RL-13. Falls only: a river's one- or two-block step is a rapid's, and its spray comes from the surf field's
    // emitters ({@link RapidSpray}), which see rock faces and lips as well as risers. See SprayRules.isFoot.
    private record Foot(int x,int y,int z,int drop,long seen,int airX,int airZ) {
        boolean open() {return airX!=0||airZ!=0;}
    }
    /** {@code open} are the feet with open air beside the water where the spray is born: particles are drawn only there,
     *  so none are spawned inside the curtain or the pool where water hides them. */
    private record Plunge(double x,double y,double z,int width,int drop,List<Foot> feet,List<Foot> open,int phase) {}
    private static final Map<Long,Foot> SURFACE_FEET=new HashMap<>(),UNDERGROUND_FEET=new HashMap<>();
    private static List<Plunge> plunges=List.of();
    private static int cursor,undergroundCursor,clusterGate;
    private static ClientLevel lastLevel;
    private static final int SIDE=2*RADIUS+1,AREA=SIDE*SIDE;
    private static final int UNDERGROUND_SIDE=2*UNDERGROUND_RADIUS+1,UNDERGROUND_AREA=UNDERGROUND_SIDE*UNDERGROUND_SIDE;
    /** A multiplier coprime with the area, so stepping the cursor by it visits every column of the square once a sweep in
     *  an order with no visible scan line. */
    private static final int STRIDE=stride(AREA),UNDERGROUND_STRIDE=stride(UNDERGROUND_AREA);
    private static int stride(int area) {
        int s=(int)(area*.618);
        while(gcd(s,area)!=1) s++;
        return s;
    }
    private static int gcd(int a,int b) {return b==0?a:gcd(b,a%b);}
    private static final int[][] SIDES={{1,0},{-1,0},{0,1},{0,-1}};

    static void tick(ClientLevel level) {
        var player=Minecraft.getInstance().player;
        if(player==null||player.level()!=level) return;
        if(level!=lastLevel) {SURFACE_FEET.clear();UNDERGROUND_FEET.clear();plunges=List.of();lastLevel=level;}
        int px=player.getBlockX(),pz=player.getBlockZ();long now=level.getGameTime();
        var pos=new BlockPos.MutableBlockPos();
        for(int i=0;i<COLUMNS;i++) {
            cursor=(cursor+STRIDE)%AREA;
            int x=px-RADIUS+cursor%SIDE,z=pz-RADIUS+cursor/SIDE;
            long key=BlockPos.asLong(x,0,z);
            var foot=foot(level,pos,x,z,now);
            if(foot==null) SURFACE_FEET.remove(key); else SURFACE_FEET.put(key,foot);
        }
        int surface=org.realisticworldgen.fabric.Heights.top(level,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,px,pz);
        boolean underground=player.getBlockY()+6<surface;
        if(!underground) UNDERGROUND_FEET.clear();
        else for(int i=0;i<UNDERGROUND_COLUMNS;i++) {
            undergroundCursor=(undergroundCursor+UNDERGROUND_STRIDE)%UNDERGROUND_AREA;
            int x=px-UNDERGROUND_RADIUS+undergroundCursor%UNDERGROUND_SIDE;
            int z=pz-UNDERGROUND_RADIUS+undergroundCursor/UNDERGROUND_SIDE;
            long key=BlockPos.asLong(x,0,z);
            if(SURFACE_FEET.containsKey(key)) {UNDERGROUND_FEET.remove(key);continue;}
            var foot=undergroundFoot(level,pos,x,z,player.getBlockY(),now);
            if(foot==null) UNDERGROUND_FEET.remove(key); else UNDERGROUND_FEET.put(key,foot);
        }
        if(--clusterGate<=0) {
            clusterGate=CLUSTER_EVERY;
            // Anything the sweep has not confirmed for two passes, or has walked away from, is gone.
            long surfaceStale=now-2L*AREA/COLUMNS-5;
            long undergroundStale=now-2L*UNDERGROUND_AREA/UNDERGROUND_COLUMNS-5;
            SURFACE_FEET.values().removeIf(f->f.seen<surfaceStale
                    ||Math.abs(f.x-px)>RADIUS+8||Math.abs(f.z-pz)>RADIUS+8);
            UNDERGROUND_FEET.values().removeIf(f->f.seen<undergroundStale
                    ||Math.abs(f.x-px)>UNDERGROUND_RADIUS+8||Math.abs(f.z-pz)>UNDERGROUND_RADIUS+8
                    ||Math.abs(f.y-player.getBlockY())>UNDERGROUND_BELOW+UNDERGROUND_ABOVE);
            plunges=cluster();
        }
        emit(level,player.getX(),player.getY(),player.getZ(),now);
    }
    /** The foot at a column: its pool-surface source and the run of moving water standing on it, or null. */
    private static Foot foot(ClientLevel level,BlockPos.MutableBlockPos pos,int x,int z,long now) {
        if(!level.hasChunk(x>>4,z>>4)) return null;
        // R399. NOT MOTION_BLOCKING: over a wooded gorge that answers with the CANOPY, the column's top is a leaf,
        // no foot is ever found, and the fall has neither spray nor voice. A fall under trees is still a fall.
        int top=org.realisticworldgen.fabric.Heights.top(level,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);
        return footAt(level,pos,x,top,z,level.getMinY(),now);
    }
    /** Finds the same real block pattern below a roof. The scan is local to the player's hearing volume and stops at
     * the surface height, so it cannot reinterpret rain, a surface river, or an arbitrary cave-water block as a fall. */
    private static Foot undergroundFoot(ClientLevel level,BlockPos.MutableBlockPos pos,int x,int z,int playerY,long now) {
        if(!level.hasChunk(x>>4,z>>4)) return null;
        int surface=org.realisticworldgen.fabric.Heights.top(level,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);
        int high=Math.min(surface-1,playerY+UNDERGROUND_ABOVE),low=Math.max(level.getMinY(),playerY-UNDERGROUND_BELOW);
        for(int y=high;y>=low;y--) {
            var fluid=level.getFluidState(pos.set(x,y,z));
            if(!fluid.is(FluidTags.WATER)||fluid.isSource()) continue;
            // One bounded trace for the highest moving-water run in this column. Retrying at every falling cell makes
            // a tall invalid sheet quadratic and can walk below the player's hearing volume.
            return footAt(level,pos,x,y,z,low,now);
        }
        return null;
    }
    private static Foot footAt(ClientLevel level,BlockPos.MutableBlockPos pos,int x,int top,int z,int low,long now) {
        var fluid=level.getFluidState(pos.set(x,top,z));
        // Only a real fall, from play: spray was showing where water was merely moving, on rapids and banks where a
        // river's surface flows over a block or two of flowing water. The column's top is the water coming over the lip,
        // which lies level (not FALLING) as it leaves the edge, so it is only required to be moving water fed sideways by
        // its river; under it there must be at least one block of FALLING water before the pool or the river below. A
        // stack of level flowing water, a river's surface over its own flow, has none and is not a fall. (Requiring the
        // top itself to be FALLING, as the first version of this did, rejected every real fall and silenced them all.)
        if(!fluid.is(FluidTags.WATER)||fluid.isSource()) return null;
        boolean fed=false;
        for(int[] d:SIDES) if(level.getFluidState(pos.set(x+d[0],top,z+d[1])).is(FluidTags.WATER)) {fed=true;break;}
        if(!fed) return null;
        int y=top-1,drop=1,falling=fluid.isFalling()?1:0;boolean landed=false;
        for(;y>=low;y--) {
            var below=level.getFluidState(pos.set(x,y,z));
            if(!below.is(FluidTags.WATER)) return null;
            // A fall ends in its pool; a step of one or two blocks lands on the river still running below it and is no fall.
            if(below.isSource()||!below.isFalling()) {landed=true;break;}
            drop++;falling++;
        }
        if(!landed||!SprayRules.isFoot(drop,falling)) return null;
        // The side of the plunge that is open air just above the pool: where spray can be seen. None means the foot is
        // walled in by the curtain or rock, and it still counts for the plunge's size and voice but draws nothing.
        int airX=0,airZ=0;
        for(int[] d:SIDES) {
            if(level.getBlockState(pos.set(x+d[0],y+1,z+d[1])).isAir()) {airX=d[0];airZ=d[1];break;}
        }
        return new Foot(x,y,z,drop,now,airX,airZ);
    }
    private static List<Plunge> cluster() {
        var left=new ArrayList<>(SURFACE_FEET.values());left.addAll(UNDERGROUND_FEET.values());
        var out=new ArrayList<Plunge>();
        while(!left.isEmpty()) {
            var group=new ArrayList<Foot>();group.add(left.removeLast());
            for(int i=0;i<group.size();i++) {
                var f=group.get(i);
                for(int j=left.size()-1;j>=0;j--) {
                    var g=left.get(j);
                    if(Math.abs(g.x-f.x)<=3&&Math.abs(g.z-f.z)<=3&&Math.abs(g.y-f.y)<=2) {group.add(g);left.remove(j);}
                }
            }
            double sx=0,sy=0,sz=0;int drop=0,minX=Integer.MAX_VALUE,minZ=Integer.MAX_VALUE;
            for(var f:group) {sx+=f.x;sy+=f.y;sz+=f.z;drop=Math.max(drop,f.drop);minX=Math.min(minX,f.x);minZ=Math.min(minZ,f.z);}
            int n=group.size();
            // The cadence is keyed to the plunge's corner, so rebuilding the groups does not restart a sound mid-loop.
            out.add(new Plunge(sx/n+.5,sy/n+1,sz/n+.5,n,drop,group,group.stream().filter(Foot::open).toList(),
                    Math.floorMod(minX*31+minZ*17,40)));
        }
        return out;
    }
    private static void emit(ClientLevel level,double px,double py,double pz,long now) {
        if(plunges.isEmpty()) return;
        var random=level.getRandom();
        var spray=new SprayTick();
        var near=new ArrayList<>(plunges);
        near.sort((a,b)->Double.compare(dist(a,px,py,pz),dist(b,px,py,pz)));
        int budget=BUDGET;
        for(int k=0;k<near.size()&&budget>0;k++) {
            var p=near.get(k);
            if(dist(p,px,py,pz)>RADIUS*RADIUS*1.5) break;
            // How hard the water arrives: height of the drop, and how much of it there is across the curtain.
            double power=Math.min(1,p.drop/24.0),breadth=Math.min(1,p.width/12.0);
            // The geyser's billow is sized by the water column it thinks it stands on: 3 + .125 per block. Asked from play to
            // be far bigger, and then scaled to the fall (below). The same
            // number also sets the burst's speed (+.25 per block), which at these sizes would fling the cloud away, so the
            // base impulse is pulled down by exactly that much and a billow rolls off the pool at a plunge's pace.
            // Sized by the drop, from play: a five-block fall's modest, a tall fall's huge. Size is 3 + .125 per claimed
            // block, so a fall is 3 + .55 size per block of drop (5 blocks: 5.8, 12: 9.6, 24: 16.2), up to 128 (19).
            int blocks=Math.clamp((int)(4.4*p.drop),13,128);
            float calm=(float)(.6+.8*power)-.25F*blocks;
            // Particles only where the plunge has open air beside it; a walled-in foot still sounds.
            if(!p.open.isEmpty()) {
            // Splash droplets off the surface under the sheet, every tick.
            int splashes=Math.min(budget,1+(int)(6*power+4*breadth));
            for(int i=0;i<splashes;i++) {
                var f=p.open.get(random.nextInt(p.open.size()));
                // Keep the draw and budget slot even when this cached foot has gone stale.
                double x=ox(f,random),z=oz(f,random),y=spray.height(level,f);
                double dx=(random.nextDouble()-.5)*.3,dy=.2+.3*power*random.nextDouble(),dz=(random.nextDouble()-.5)*.3;
                if(Double.isFinite(y))level.addParticle(ParticleTypes.SPLASH,x,y,z,dx,dy,dz);
            }
            budget-=splashes;
            // The geyser's white billows, rolling off the plunge.
            if(budget>0&&random.nextFloat()<.25+.5*power+.25*breadth) {
                var f=p.open.get(random.nextInt(p.open.size()));
                double x=ox(f,random),z=oz(f,random),y=spray.height(level,f);
                if(Double.isFinite(y))level.addParticle(new GeyserBaseParticleOptions(ParticleTypes.GEYSER_BASE,blocks,calm),x,y+.05,z,0,0,0);
                budget--;
            }
            // A burst of puffs now and then, more from a bigger fall.
            if(budget>0&&(now+p.phase)%10==0) {
                int puffs=Math.min(budget,1+(int)(4*power+3*breadth));
                for(int i=0;i<puffs;i++) {
                    var f=p.open.get(random.nextInt(p.open.size()));
                    double x=ox(f,random),z=oz(f,random),y=spray.height(level,f);
                    if(Double.isFinite(y))level.addParticle(new GeyserBaseParticleOptions(ParticleTypes.GEYSER_POOF,blocks,calm+.5F),x,y+.05,z,0,0,0);
                }
                budget-=puffs;
            }
            // Under a tall fall, spray thrown back up the curtain.
            if(budget>0&&p.drop>=12&&random.nextFloat()<.1+.3*power) {
                var f=p.open.get(random.nextInt(p.open.size()));
                double x=ox(f,random),z=oz(f,random),y=spray.height(level,f);
                if(Double.isFinite(y))level.addParticle(new GeyserParticleOptions(ParticleTypes.GEYSER_PLUME,Math.clamp(p.drop/6,1,4)),x,y,z,0,0,0);
                budget--;
            }
            }
        }
    }
    /** R242. What one plunge sounds like: where it is, how big it is, and the three numbers that were already worked
     *  out here to decide how far its voice carried and how loud and how deep it was.
     *
     *  Those numbers are not re-derived by {@link WaterVoices}, and that is deliberate. The spray and the sound are the
     *  same fall: if one measured the drop and the other measured it again, a change to either would quietly put the
     *  look and the voice of a waterfall out of step. There is one measurement, taken here, and both read it.
     *
     *  {@code airX,airZ} is the side the spray comes off, which is the OPEN side of the plunge -- so it is also the side
     *  a player is standing in front of the fall on, and the far side is behind the curtain. */
    record Voice(double x,double y,double z,int drop,int width,double hear,float volume,float pitch,
                 int airX,int airZ) {}

    /** Every plunge the sweep is holding, as voices. */
    static List<Voice> voices() {
        if(plunges.isEmpty()) return List.of();
        var out=new ArrayList<Voice>(plunges.size());
        for(var p:plunges) {
            double power=Math.min(1,p.drop/24.0),breadth=Math.min(1,p.width/12.0);
            // The same hearing radius, volume and pitch this plunge's voice has always used: a small fall is a rush you
            // have to be near, a tall wide one is heard across a valley, and a big one is deeper as well as louder.
            double hear=Math.clamp(4+1.2*p.drop+4*breadth,6,32);
            float volume=(float)Math.clamp(.15+p.drop/16.0+.3*breadth,.2,2);
            float pitch=(float)Math.clamp(1.1-.35*power-.1*breadth,.7,1.1);
            var open=p.open.isEmpty()?null:p.open.getFirst();
            out.add(new Voice(p.x,p.y,p.z,p.drop,p.width,hear,volume,pitch,
                    open==null?0:open.airX,open==null?0:open.airZ));
        }
        return out;
    }

    /** R368. The cloud of drops one plunge is throwing: where it is, how far out the spray reaches and how thick it is.
     *  A rainbow needs drops in the air and this is the only place in the mod that knows where they are, so rather than
     *  have {@link Rainbows} sweep for waterfall feet a second time, the plunges this sweep already found are read out.
     *  The radius is the height and breadth of the fall taken together, since a taller, wider fall throws its spray
     *  further; the thickness is how much water is in it, which is what decides whether a bow can stand there at all. */
    record Cloud(double x,double y,double z,double radius,double thickness) {}
    static List<Cloud> clouds() {
        if(plunges.isEmpty()) return List.of();
        var out=new ArrayList<Cloud>(plunges.size());
        for(var p:plunges) {
            double power=Math.min(1,p.drop/24.0),breadth=Math.min(1,p.width/12.0);
            out.add(new Cloud(p.x,p.y+1.2+2.5*power,p.z,2.0+5.5*power+3.0*breadth,Math.min(1,.25+.55*power+.45*breadth)));
        }
        return out;
    }

    // Plunges are shared with audio and outlive the scanned blocks. Recheck the chosen
    // contact only, without loading either chunk. Memoize consecutive draws for this tick.
    private static final class SprayTick {
        private final BlockPos.MutableBlockPos pos=new BlockPos.MutableBlockPos();
        private Foot last;
        private double height;

        double height(ClientLevel level,Foot f) {
            if(last!=f) {
                last=f;
                int ax=f.x+f.airX,az=f.z+f.airZ;
                var chunks=level.getChunkSource();
                var pool=chunks.getChunk(f.x>>4,f.z>>4,ChunkStatus.FULL,false);
                var side=(ax>>4)==(f.x>>4)&&(az>>4)==(f.z>>4)?pool:chunks.getChunk(ax>>4,az>>4,ChunkStatus.FULL,false);
                height=surface(pool,side,pos,f.x,f.y,f.z,ax,az);
            }
            return height;
        }
    }

    // Match footAt at the base of the sheet. A missing chunk must not masquerade as air.
    static double surface(BlockGetter pool,BlockGetter side,BlockPos.MutableBlockPos pos,int x,int y,int z,int ax,int az) {
        if(pool==null||side==null||!side.getBlockState(pos.set(ax,y+1,az)).isAir())return Double.NaN;
        var sheet=pool.getFluidState(pos.set(x,y+1,z));
        if(!sheet.is(FluidTags.WATER)||sheet.isSource()||!sheet.isFalling())return Double.NaN;
        var water=pool.getFluidState(pos.set(x,y,z));
        if(!water.is(FluidTags.WATER)||!water.isSource()&&water.isFalling())return Double.NaN;
        return y+water.getHeight(pool,pos);
    }

    /** A point at the open side of a foot: on the boundary between its water and the air beside it, spread along it. */
    private static double ox(Foot f,net.minecraft.util.RandomSource random) {
        return f.x+.5+(f.airX!=0?f.airX*(.55+.3*random.nextDouble()):random.nextDouble()-.5);
    }
    private static double oz(Foot f,net.minecraft.util.RandomSource random) {
        return f.z+.5+(f.airZ!=0?f.airZ*(.55+.3*random.nextDouble()):random.nextDouble()-.5);
    }
    private static double dist(Plunge p,double x,double y,double z) {double dx=p.x-x,dy=p.y-y,dz=p.z-z;return dx*dx+dy*dy+dz*dz;}
}
