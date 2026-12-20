package org.realisticworldgen.client;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.fabric.AtmosphereContent;
import org.realisticworldgen.fabric.RockContent;
import org.realisticworldgen.fabric.WorldgenContent;
import java.util.ArrayList;
import java.util.List;

/** R373. A step answers what it lands on, and how fast.
 *
 *  Walking over a world where every surface behaves the same is the quietest way a world tells a player it is not real.
 *  So a footfall here reads the block it landed on and throws what that block would throw: a puff of DUST off dry dirt,
 *  desert pavement and gravel; SPATTER off mud and wet peat; POWDER out of deep snow; a spray of GRAINS out of dry sand,
 *  which is the loudest step in the world and the one that moves most; a SPLASH in shallow water; and off stone, grass,
 *  wood and everything else that does not come loose, NOTHING AT ALL, which matters more than any of the rest. A world
 *  where every step smokes is as wrong as one where none does.
 *
 *  THE SLIDE. On a steep face of something loose -- a dune's lee, a scree apron (R276), a bank of unsettled snow -- a
 *  step does not just throw grains, it STARTS THE SURFACE MOVING: a sheet of them running away downslope for a second or
 *  two with the material's own falling sound under it. The slope is read from four heightmap samples round the foot, so
 *  a slide happens where the ground really does fall away and nowhere else, and it is capped to one slide a second per
 *  walker so a run down a dune is a series of slips rather than a continuous avalanche. R375's half of that is the dust:
 *  the grains run away downslope and come to rest, but the cloud they raised stays hanging over the line they took and
 *  drifts off on the wind, which is how a player across a valley can see which slope has just moved.
 *
 *  Every step is counted rather than hooked: each living thing in {@link Air}'s shared list carries a running total of
 *  how far it has walked, and a footfall is spent every {@link #STRIDE} blocks of it, scaled by how big the animal is, so
 *  a rabbit patters and a musk ox does not. That works for every creature in the game and every one this mod adds,
 *  without touching a single entity class. */
final class Footfalls implements AirEffect {
    /** Blocks walked between one footfall and the next, for an animal of a player's build. */
    static final double STRIDE=1.9;
    /** How far a footfall is worth drawing from. */
    static final double FAR=26;
    /** Ticks a walker must wait between one slide and the next. */
    static final int SLIDE_GAP=20;
    /** How far the ground must fall away within three blocks of the foot before a step can start it moving: three for
     *  scree, snow and dust, and two for SAND, whose lee faces stand at the angle of repose -- thirty-three degrees falls
     *  two blocks in three, and a face at repose is exactly the one a foot sets running. At three, a dune's thirty-three
     *  degree slip face read as too gentle to move and the only sand that ever slid was a cliff. */
    static final int SLIDE_DROP=3,SAND_DROP=2;
    /** The mod's own sands, which exist as a data tag without a Java constant anywhere; named here rather than listed
     *  block by block, so a sand a later lane adds to the tag is walked on correctly without a line changed here. */
    static final net.minecraft.tags.TagKey<net.minecraft.world.level.block.Block> SANDS=net.minecraft.tags.TagKey.create(
            net.minecraft.core.registries.Registries.BLOCK,
            net.minecraft.resources.Identifier.fromNamespaceAndPath(org.realisticworldgen.fabric.RealisticWorldgen.ID,"sands"));

    /** What a step throws. */
    enum Kind {NONE,DUST,SPATTER,POWDER,SAND,SPLASH}
    /** One walker's running total, and when it last started a slide. */
    private static final class Walk {double x,z,walked;long slide;boolean seen;}
    /** A step waiting to be paid for out of this tick's budget. */
    private record Step(double x,double y,double z,double dx,double dz,Kind kind,double effort,boolean slide,double slideX,double slideZ) {}

    private final Int2ObjectOpenHashMap<Walk> walks=new Int2ObjectOpenHashMap<>();
    private final List<Step> steps=new ArrayList<>();

    @Override public String name() {return "footfalls";}
    @Override public double cap() {return 40;}

    @Override public double want(Air.State s) {
        steps.clear();
        for(var walk:walks.values()) walk.seen=false;
        for(var entity:s.living) {
            var walk=walks.computeIfAbsent(entity.getId(),id->{
                var fresh=new Walk();fresh.x=entity.getX();fresh.z=entity.getZ();return fresh;
            });
            walk.seen=true;
            double dx=entity.getX()-walk.x,dz=entity.getZ()-walk.z;
            walk.x=entity.getX();walk.z=entity.getZ();
            if(!entity.onGround()||entity.isPassenger()) continue;
            double moved=Math.sqrt(dx*dx+dz*dz);
            if(moved<.005) continue;
            // A bigger animal takes a longer stride, so the count answers the creature rather than the clock.
            double stride=STRIDE*Math.clamp(entity.getBbWidth(),.35,2.2);
            walk.walked+=moved;
            if(walk.walked<stride) continue;
            walk.walked=0;
            double distance=s.distance(entity.getX(),entity.getY(),entity.getZ());
            if(distance>FAR) continue;
            step(s,entity,walk,dx,dz,moved,Air.fade(distance,10,FAR));
        }
        // A walker that has left, or died, stops being remembered.
        walks.values().removeIf(w->!w.seen);
        double want=0;
        for(var step:steps) want+=weight(step);
        return want;
    }

    /** Work out one footfall and queue it. */
    private void step(Air.State s,LivingEntity entity,Walk walk,double dx,double dz,double moved,double near) {
        if(near<=0) return;
        var level=s.level;
        int fx=entity.getBlockX(),fy=(int)Math.floor(entity.getY()-.02),fz=entity.getBlockZ();
        var pos=s.scratch.set(fx,fy,fz);
        var ground=level.getBlockState(pos);
        // Water first: a foot in shallow water splashes whatever is under it.
        if(level.getFluidState(s.scratch.set(fx,fy+1,fz)).is(FluidTags.WATER)
                ||ground.getFluidState().is(FluidTags.WATER)) {
            queue(entity,dx,dz,moved,Kind.SPLASH,near,fy+1,false,0,0);
            return;
        }
        var kind=kind(s,ground);
        if(kind==Kind.NONE) return;
        // A loose surface on a steep face comes away under the foot. Four heightmap reads say which way it falls.
        boolean slide=false;double slideX=0,slideZ=0;
        if((kind==Kind.SAND||kind==Kind.POWDER||kind==Kind.DUST)&&s.time-walk.slide>SLIDE_GAP) {
            int best=fy;
            for(int[] d:new int[][]{{3,0},{-3,0},{0,3},{0,-3},{2,2},{-2,2},{2,-2},{-2,-2}}) {
                // R399: past the canopy, or a slope under trees falls away in whatever direction the branches do.
                // The neighbour's TOP BLOCK, to set against fy, which is the block under the foot. Level.getHeight answers
                // with the free block OVER the top one (the chunk's answer plus one), and this used to compare that
                // straight against fy, so every drop read a block shallower than it was and a slope had to fall four
                // blocks, not the three SLIDE_DROP says, before a step would start it moving.
                int top=org.realisticworldgen.fabric.Heights.top(level,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,fx+d[0],fz+d[1]);
                if(top<best) {best=top;slideX=d[0];slideZ=d[1];}
            }
            if(fy-best>=(kind==Kind.SAND?SAND_DROP:SLIDE_DROP)) {
                slide=true;walk.slide=s.time;
                double length=Math.hypot(slideX,slideZ);
                slideX/=length;slideZ/=length;
                // The material's own falling sound, quiet and low: a sheet of grains letting go, not a block breaking.
                var fall=ground.getSounds(level).fallSound();
                if(fall.isPresent()) level.playLocalSound(entity.getX(),entity.getY(),entity.getZ(),fall.get().value(),
                        SoundSource.BLOCKS,.28F+.12F*(float)near,.62F+s.random.nextFloat()*.18F,false);
            }
        }
        queue(entity,dx,dz,moved,kind,near,fy+1,slide,slideX,slideZ);
    }
    private void queue(LivingEntity entity,double dx,double dz,double moved,Kind kind,double near,int y,
                       boolean slide,double slideX,double slideZ) {
        double length=Math.max(1e-6,Math.hypot(dx,dz));
        steps.add(new Step(entity.getX(),y+.02,entity.getZ(),dx/length,dz/length,kind,
                Math.clamp(moved/.22,.2,1.6)*near,slide,slideX,slideZ));
    }
    /** How many particles this step is worth before the budget is shared out. */
    private static double weight(Step step) {
        double base=switch(step.kind) {
            case SAND->3.5;case POWDER->4.0;case SPATTER->2.4;case DUST->2.2;case SPLASH->3.0;case NONE->0;
        };
        return base*step.effort+(step.slide?14:0);
    }

    @Override public void emit(Air.State s,double share) {
        if(steps.isEmpty()||share<=0) return;
        double total=0;
        for(var step:steps) total+=weight(step);
        if(total<=0) return;
        for(var step:steps) {
            int count=Air.count(s,share*weight(step)/total);
            for(int i=0;i<count;i++) spend(s,step,i);
        }
    }

    private void spend(Air.State s,Step step,int index) {
        var random=s.random;
        double spread=.16+.10*random.nextDouble();
        double x=step.x+(random.nextDouble()-.5)*.42,z=step.z+(random.nextDouble()-.5)*.42;
        double y=step.y+random.nextDouble()*.06;
        if(!Air.inSight(s,x,y,z)) return;
        if(step.slide) {
            // The sheet letting go: grains running away downslope, faster than the walker and going the way the ground
            // falls rather than the way the foot was pointing.
            if(index%2==0) {
                double run=.12+random.nextDouble()*.16;
                Air.draw(s,AtmosphereContent.STEP_GRAIN,x,y,z,
                        step.slideX*run+(random.nextDouble()-.5)*.05,.02+random.nextDouble()*.05,
                        step.slideZ*run+(random.nextDouble()-.5)*.05);
                return;
            }
            // R375. And the dust the sheet raised, which does NOT go with it: it is left hanging over the line the slide
            // took, drifting on the wind and settling, so a player across the valley can see where a slope has just moved
            // some time after the grains themselves have come to rest.
            double behind=random.nextDouble()*2.5;
            Air.draw(s,AtmosphereContent.STEP_PUFF,
                    x+step.slideX*behind,y+.25+random.nextDouble()*.8,z+step.slideZ*behind,
                    s.windX*1.5+(random.nextDouble()-.5)*.02,.006+.014*random.nextDouble(),
                    s.windZ*1.5+(random.nextDouble()-.5)*.02);
            return;
        }
        switch(step.kind) {
            // Sand is thrown: it leaves the foot forward and low and falls back within a block.
            case SAND->Air.draw(s,AtmosphereContent.STEP_GRAIN,x,y,z,
                    -step.dx*(.05+.10*step.effort)+(random.nextDouble()-.5)*spread,
                    .07+.09*random.nextDouble()*step.effort,
                    -step.dz*(.05+.10*step.effort)+(random.nextDouble()-.5)*spread);
            // Deep snow is pushed: a cloud of powder that hangs where the leg went through it.
            case POWDER->Air.draw(s,AtmosphereContent.STEP_PUFF,x,y+.10,z,
                    -step.dx*.04+(random.nextDouble()-.5)*spread*.7,.035+.05*random.nextDouble(),
                    -step.dz*.04+(random.nextDouble()-.5)*spread*.7);
            // Mud is flung: heavy, fast, and back along the foot, and it does not hang about.
            case SPATTER->Air.draw(s,AtmosphereContent.STEP_GRAIN,x,y,z,
                    -step.dx*(.09+.12*step.effort)+(random.nextDouble()-.5)*spread,
                    .10+.10*random.nextDouble(),-step.dz*(.09+.12*step.effort)+(random.nextDouble()-.5)*spread);
            // Dust is raised: it goes nowhere much, spreads low and settles.
            case DUST->Air.draw(s,AtmosphereContent.STEP_PUFF,x,y,z,
                    (random.nextDouble()-.5)*spread*.8+s.windX,.012+.02*random.nextDouble(),
                    (random.nextDouble()-.5)*spread*.8+s.windZ);
            case SPLASH->Air.draw(s,net.minecraft.core.particles.ParticleTypes.SPLASH,x,y,z,
                    (random.nextDouble()-.5)*.2,.12+.16*random.nextDouble()*step.effort,(random.nextDouble()-.5)*.2);
            case NONE->{}
        }
    }

    /** What this ground throws when it is stepped on. The answer for most of the world is nothing. */
    static Kind kind(Air.State s,BlockState ground) {
        if(ground.is(Blocks.POWDER_SNOW)||ground.is(Blocks.SNOW_BLOCK)||ground.is(Blocks.SNOW)) return Kind.POWDER;
        if(ground.is(Blocks.MUD)||ground.is(Blocks.MUDDY_MANGROVE_ROOTS)||ground.is(Blocks.CLAY)
                ||ground.is(Blocks.SOUL_SAND)) return Kind.SPATTER;
        // Peat is wet ground where it is being made and dry where it has been cut and dried; rain decides which.
        if(ground.is(WorldgenContent.PEAT)||ground.is(WorldgenContent.SPHAGNUM_MOSS)||ground.is(WorldgenContent.RED_SPHAGNUM))
            return s.rain>.05F?Kind.SPATTER:Kind.NONE;
        // Sand only when it is dry: wet sand packs, which is why a beach in the rain does not smoke behind a walker.
        if(ground.is(BlockTags.SAND)||ground.is(SANDS)) return s.rain>.35F?Kind.NONE:Kind.SAND;
        if(ground.is(Blocks.GRAVEL)||ground.is(RockContent.GRAVELS_TAG)||ground.is(Blocks.DIRT)||ground.is(Blocks.COARSE_DIRT)
                ||ground.is(Blocks.ROOTED_DIRT)||ground.is(Blocks.PODZOL)||ground.is(Blocks.DIRT_PATH)
                ||ground.is(WorldgenContent.DRIED_MUD)||ground.is(Blocks.TERRACOTTA)||ground.is(WorldgenContent.GYPSUM))
            return s.rain>.2F?Kind.NONE:Kind.DUST;
        return Kind.NONE;
    }
}
