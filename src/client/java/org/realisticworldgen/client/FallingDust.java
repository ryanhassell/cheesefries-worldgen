package org.realisticworldgen.client;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.fabric.AtmosphereContent;
import org.realisticworldgen.fabric.RockContent;
import java.util.ArrayList;
import java.util.List;

/** R375. Things that fall leave their dust in the air.
 *
 *  Three causes, one shape. Something loose lets go, runs down the fall line and stops where the ground flattens; the
 *  cloud it raised is not the same object -- it weighs nothing, it is PUSHED, so it runs faster than the mass, it
 *  keeps going after the mass has stopped, and it is still hanging over the line some time later. {@link AirSlide} is
 *  that motion and is checked offline; everything here is where the fall line goes and what the material is.
 *
 *  <h2>What sets one off</h2>
 *  <ul>
 *  <li>A BLOCK THAT IS ACTUALLY FALLING. Gravel, sand and everything else with gravity in it become
 *      {@link FallingBlockEntity} when they are undermined, and one of those is a fact about the world rather than a
 *      guess about it: it trails its own dust as it goes and throws a puff where it lands. This is the part of R375
 *      that needs no landform at all, and it is the part a player sees most, because it fires every time they dig out
 *      from under a gravel bank.</li>
 *  <li>A LOOSE SLOPE LETTING GO. R375 asks this of R276's scree aprons, and R276 IS NOT BUILT -- there are no aprons
 *      in the world yet and this lane must not invent one. So it is hung off the loose rock that does exist: a
 *      column whose top block is gravel, or one of the mod's own gravels ({@link RockContent#GRAVELS_TAG}), standing
 *      on a face that falls away {@link #ROCK_DROP} blocks within four. That is the same physical test R276's aprons
 *      will pass the day they land, so when they do, this fires ON them without a line changed -- and until then it
 *      fires on river-cut gravel banks and mountain gravel, which are the loose rock the world has. It is rare, it
 *      moves no blocks and it leaves nothing behind: it says a slope is moving, and R276 is what will make it true.</li>
 *  <li>AN AVALANCHE. R283's chutes are not built either, so the same physical test finds the same thing without
 *      them: a steep face of snow with a long drop under it, in country cold enough to hold it. It is much rarer than
 *      the rock, it runs much further and much faster, and its powder blast outruns it and carries on past the foot
 *      of the slope, which is the whole of what R375 asks for and the reason the arithmetic is written where it can
 *      be checked.</li>
 *  </ul>
 *
 *  <h2>What is not here</h2>
 *  R375's third clause -- lightning inside an erupting volcano's ash plume -- has nothing to stand in. This mod has
 *  lava flows, obsidian flows, lava tubes and fumaroles, and no eruption column anywhere: there is no ash plume in
 *  the world, and a client that drew lightning in the sky over a lava field would be inventing the landform rather
 *  than reporting it. It waits for the plume.
 *
 *  Nothing here touches the server, and none of it is heard beyond the material's own sound: a sheet letting go plays
 *  the block's own fall sound, quietly, exactly as a footfall's slide does. */
final class FallingDust implements AirEffect {
    /** How far a falling block is worth drawing from, and how far a slide is. A block is an ENTITY, so {@link Air}'s
     *  shared list bounds it at 36 blocks whatever is written here; a slide is not an entity and is not bounded by
     *  anything but this, so it reaches the far side of a valley, as only the wind's own dust devils otherwise do. */
    static final double BLOCK_FAR=36,SLIDE_NEAR=40,SLIDE_FAR=150;
    /** Ticks between sweeps for a slope that could go, and how many columns a sweep looks at. */
    static final int GATE=40,PROBES=10;
    /** How far round the player a sweep looks for one. */
    static final int REACH=64;
    /** How far the ground must fall away within four blocks before rock, or snow, can let go. */
    static final int ROCK_DROP=5,SNOW_DROP=9;
    /** The chance a found slope actually lets go on a given sweep. Rock is uncommon; an avalanche is an event. */
    static final double ROCK_ODDS=.055,SNOW_ODDS=.014;
    /** How long each runs, and how fast, in blocks a tick. */
    static final int ROCK_LIFE=70,SNOW_LIFE=150;
    static final double ROCK_SPEED=.22,SNOW_SPEED=.62;
    /** Slides that may be running at once, over all causes. */
    static final int LIVE=2;
    /** Particles a tick a live slide asks for, what one falling block asks for while it is in the air, and what a
     *  landing throws in one burst. The steady rates are deliberately low and the EVENTS are not: a player said from
     *  play that this mod has too many particles, and a continuous trickle is what that complaint is about. */
    static final double SLIDE_RATE=7.5,BLOCK_RATE=.8,LAND_BURST=9;

    /** A mass that has let go: where it started, which way the ground falls, and what it is made of. */
    private static final class Slide {
        double x,y,z,dx,dz,speed;int age,life;boolean snow;
        /** Where the mass stopped, once the ground under it went flat. The cloud runs on past it. */
        double stopped=-1;
    }
    /** A block in the air, so that its landing can be told from its leaving. */
    private static final class Falling {double x,y,z;boolean seen;}

    private final List<Slide> slides=new ArrayList<>();
    private final Int2ObjectOpenHashMap<Falling> falling=new Int2ObjectOpenHashMap<>();
    /** This tick's landings and this tick's blocks still in the air, each as {x,y,z,nearness}. */
    private final List<double[]> landings=new ArrayList<>(),trails=new ArrayList<>();
    private int gate;
    private double blocks;

    @Override public String name() {return "falling dust";}
    @Override public double cap() {return 32;}

    @Override public double want(Air.State s) {
        landings.clear();trails.clear();blocks=0;
        air(s);
        if(--gate<=0) {gate=GATE;look(s);}
        double want=0;
        // A slide ages and ends HERE rather than where it is drawn, because want is called every tick for every
        // effect and emit is not: one that ran out of sight would otherwise stop ageing, never end, and hold one of
        // the two slots open for ever.
        var running=slides.iterator();
        while(running.hasNext()) {
            var slide=running.next();
            if(++slide.age>=slide.life) {running.remove();continue;}
            want+=SLIDE_RATE*Air.fade(reach(s,slide),SLIDE_NEAR,SLIDE_FAR);
        }
        for(var landing:landings) want+=LAND_BURST*landing[3];
        return want+blocks;
    }

    /** Blocks that are in the air right now, and the ones that were last tick and are not now -- which is a landing,
     *  and is where the puff goes. Nothing is timed: a block that never fell never throws anything. */
    private void air(Air.State s) {
        for(var known:falling.values()) known.seen=false;
        for(var entity:s.entities) {
            if(!(entity instanceof FallingBlockEntity block)) continue;
            var known=falling.computeIfAbsent(block.getId(),id->new Falling());
            known.seen=true;
            known.x=block.getX();known.y=block.getY();known.z=block.getZ();
            double near=Air.fade(s.distance(known.x,known.y,known.z),12,BLOCK_FAR);
            // Only a block that is really moving trails anything: one resting on the ground for a tick before it
            // turns back into a block is not a fall.
            if(near>0&&block.getDeltaMovement().y<-.12) {
                blocks+=BLOCK_RATE*near;
                trails.add(new double[]{known.x,known.y,known.z,near});
            }
        }
        var each=falling.int2ObjectEntrySet().iterator();
        while(each.hasNext()) {
            var known=each.next().getValue();
            if(known.seen) continue;
            each.remove();
            double near=Air.fade(s.distance(known.x,known.y,known.z),12,BLOCK_FAR);
            if(near>0) landings.add(new double[]{known.x,known.y,known.z,near});
        }
    }

    /** A sweep for a face that could let go, and the roll that decides whether one does. */
    private void look(Air.State s) {
        if(slides.size()>=LIVE||s.underwater) return;
        var random=s.random;
        int px=s.player.getBlockX(),pz=s.player.getBlockZ();
        for(int i=0;i<PROBES;i++) {
            double angle=random.nextDouble()*Math.PI*2,radius=REACH*Math.sqrt(random.nextDouble());
            int x=px+(int)Math.round(Math.cos(angle)*radius),z=pz+(int)Math.round(Math.sin(angle)*radius);
            int top=s.top(x,z);                                   // R399: the ground, never the canopy over it
            var ground=s.level.getBlockState(s.scratch.set(x,top,z));
            boolean snow=snow(ground),rock=!snow&&loose(ground);
            if(!snow&&!rock) continue;
            if(snow&&!s.freezing) continue;
            // Which way the ground falls, and how hard. Eight samples at four blocks: a face, not a step.
            int best=top;double dx=0,dz=0;
            for(int[] d:new int[][]{{4,0},{-4,0},{0,4},{0,-4},{3,3},{-3,3},{3,-3},{-3,-3}}) {
                int other=s.top(x+d[0],z+d[1]);
                if(other<best) {best=other;dx=d[0];dz=d[1];}
            }
            int drop=top-best;
            if(drop<(snow?SNOW_DROP:ROCK_DROP)) continue;
            if(random.nextDouble()>=(snow?SNOW_ODDS:ROCK_ODDS)) continue;
            double length=Math.hypot(dx,dz);
            if(length<1e-6) continue;
            var slide=new Slide();
            slide.x=x+.5;slide.y=top+1;slide.z=z+.5;
            slide.dx=dx/length;slide.dz=dz/length;
            slide.snow=snow;
            slide.speed=snow?SNOW_SPEED:ROCK_SPEED;
            slide.life=snow?SNOW_LIFE:ROCK_LIFE;
            slides.add(slide);
            // The material's own voice and nothing new: a sheet letting go, the way a footfall's slide says it.
            var fall=ground.getSounds(s.level).fallSound();
            if(fall.isPresent()) s.level.playLocalSound(slide.x,slide.y,slide.z,fall.get().value(),SoundSource.BLOCKS,
                    snow?.9F:.45F,snow?.55F:.75F,false);
            return;
        }
    }

    /** How far off a slide's cloud is right now. */
    private double reach(Air.State s,Slide slide) {
        double along=AirSlide.lead(slide.speed,slide.age);
        return s.distance(slide.x+slide.dx*along,slide.y,slide.z+slide.dz*along);
    }

    @Override public void emit(Air.State s,double share) {
        if(share<=0) return;
        double total=0;
        for(var slide:slides) total+=SLIDE_RATE*Air.fade(reach(s,slide),SLIDE_NEAR,SLIDE_FAR);
        for(var landing:landings) total+=LAND_BURST*landing[3];
        total+=blocks;
        if(total<=0) return;
        var random=s.random;
        // A block on its way down: a thin trail off its underside, which is the dust it is stripping off itself.
        for(var trail:trails) {
            int count=Air.count(s,share*BLOCK_RATE*trail[3]/total);
            for(int i=0;i<count;i++) {
                double x=trail[0]+(random.nextDouble()-.5)*.6,y=trail[1]-.1,z=trail[2]+(random.nextDouble()-.5)*.6;
                if(!Air.inSight(s,x,y,z)) continue;
                Air.draw(s,AtmosphereContent.STEP_PUFF,x,y,z,
                        s.windX+(random.nextDouble()-.5)*.02,.004,s.windZ+(random.nextDouble()-.5)*.02);
            }
        }
        // And where it landed: the puff jumps outward along the ground rather than up, because that is what the air
        // pushed out from under a falling thing does.
        for(var landing:landings) {
            int count=Air.count(s,share*LAND_BURST*landing[3]/total);
            for(int i=0;i<count;i++) {
                double angle=random.nextDouble()*Math.PI*2,out=.15+random.nextDouble()*.22;
                double x=landing[0]+(random.nextDouble()-.5)*.5,y=landing[1]+.1,z=landing[2]+(random.nextDouble()-.5)*.5;
                if(!Air.inSight(s,x,y,z)) continue;
                Air.draw(s,AtmosphereContent.STEP_PUFF,x,y,z,
                        Math.cos(angle)*out,.02+random.nextDouble()*.03,Math.sin(angle)*out);
            }
        }
        for(var slide:slides) {
            double near=Air.fade(reach(s,slide),SLIDE_NEAR,SLIDE_FAR);
            run(s,slide,Air.count(s,share*SLIDE_RATE*near/total));
        }
    }

    /** One tick of a slide: the mass on the ground, and the cloud ahead of it. */
    private void run(Air.State s,Slide slide,int count) {
        var random=s.random;
        double mass=AirSlide.run(slide.speed,slide.age);
        double cloud=AirSlide.lead(slide.speed,slide.age);
        // Where the mass is, the ground is followed rather than assumed: a slide hugs the slope, and when the slope
        // runs out the mass stops there. The cloud does not -- R375's "past the foot of the slope" is this line.
        double mx=slide.x+slide.dx*mass,mz=slide.z+slide.dz*mass;
        int under=s.top((int)Math.floor(mx),(int)Math.floor(mz));
        if(slide.stopped<0&&slide.age>AirSlide.RAMP&&under>=slide.y-mass*.12) slide.stopped=mass;
        if(slide.stopped>=0) {mass=slide.stopped;mx=slide.x+slide.dx*mass;mz=slide.z+slide.dz*mass;
            under=s.top((int)Math.floor(mx),(int)Math.floor(mz));}
        double my=under+1;
        double cx=slide.x+slide.dx*cloud,cz=slide.z+slide.dz*cloud;
        double cy=s.top((int)Math.floor(cx),(int)Math.floor(cz))+1;
        double wide=AirSlide.spread(slide.age)*(slide.snow?1.6:1);
        double fade=1-slide.age/(double)slide.life;
        for(int i=0;i<count;i++) {
            if(i%3==0&&slide.stopped<0) {
                // The mass itself: grains running away downslope, hugging the ground, going where it falls.
                double x=mx+(random.nextDouble()-.5)*wide,z=mz+(random.nextDouble()-.5)*wide;
                if(!Air.inSight(s,x,my,z)) continue;
                double speed=slide.speed*(.7+random.nextDouble()*.6);
                Air.draw(s,AtmosphereContent.STEP_GRAIN,x,my+random.nextDouble()*.4,z,
                        slide.dx*speed,.02+random.nextDouble()*.06,slide.dz*speed);
                continue;
            }
            // The cloud: ahead of the mass, spreading, lifting a little, and left behind to drift on the wind and
            // settle, which is how a player across the valley sees where a slope has just moved.
            double x=cx+(random.nextDouble()-.5)*wide,z=cz+(random.nextDouble()-.5)*wide;
            double y=cy+random.nextDouble()*wide*(slide.snow?.9:.5);
            if(!Air.inSight(s,x,y,z)) continue;
            Air.draw(s,AtmosphereContent.STEP_PUFF,x,y,z,
                    slide.dx*slide.speed*.35*fade+s.windX*1.5+(random.nextDouble()-.5)*.03,
                    .01+random.nextDouble()*.04*(slide.snow?2:1),
                    slide.dz*slide.speed*.35*fade+s.windZ*1.5+(random.nextDouble()-.5)*.03);
        }
    }

    /** Snow that is loose enough to go. */
    static boolean snow(BlockState state) {
        return state.is(Blocks.SNOW_BLOCK)||state.is(Blocks.POWDER_SNOW)||state.is(Blocks.SNOW);
    }
    /** Loose rock, which is what R276's scree will be made of and what the world already has where a river has cut a
     *  bank or a mountain has shed its own. */
    static boolean loose(BlockState state) {
        return state.is(Blocks.GRAVEL)||state.is(RockContent.GRAVELS_TAG)||state.is(BlockTags.SAND);
    }
}
