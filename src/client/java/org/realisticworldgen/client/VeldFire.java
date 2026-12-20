package org.realisticworldgen.client;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.fabric.FynbosAshBlock;
import org.realisticworldgen.fabric.FynbosContent;

/** R392. What a fynbos fire puts in the air: flame low over the burning columns, thick smoke off them, and from further
 *  away the pale column of smoke that tells a player a hillside is burning before they can see a flame.
 *
 *  The fire itself is the blocks' ({@code FynbosCycle}): burning ash is a column with the fire still on it, it lights
 *  the ground round it, and it passes the flame on when it goes out. This draws what that fire looks like and nothing
 *  more, through the one budget every atmosphere effect shares, so a fire under a storm at dusk thins with everything
 *  else instead of taking the particles the rain was going to use.
 *
 *  FINDING THE FIRE is the cost, and it is kept off the ground a player is not near. Nothing is looked for at all unless
 *  the survey has a fynbos within its reach. Then a SWEEP reads a few dozen columns a tick of a grid round the player, the
 *  top block of each by the world-surface heightmap -- burning ash is a layer on the ground and nothing stands over it,
 *  because the plant it replaced has burnt -- and keeps the columns that are alight. Every particle re-reads its column
 *  before it is drawn and drops it when the flame has gone out, so the list follows the front as it moves.
 *
 *  NEAR, where the game draws a particle in the ordinary way, the column gives flame and heavy smoke. FAR, past
 *  {@link Air#CULL}, it gives only the long-lived rising smoke a campfire gives, drawn through {@link Air#draw} so the
 *  game does not throw it away, and faded out by {@link #FAR}: a fire half a kilometre off is a smudge on the sky, and
 *  that is what it should be. */
final class VeldFire implements AirEffect {
    /** Blocks from the player the sweep reads, and the step of its grid. A front is dozens of columns wide, so a grid of
     *  three still finds every fire that could matter. */
    static final int RADIUS=96,STEP=3,SWEEP=60;
    /** Burning columns held at once. More than this is a fire big enough that thinning it is invisible. */
    static final int HELD=96;
    /** Particles a tick a burning column would like, near and far, and the distance at which it has faded out. */
    static final double NEAR_RATE=.9,FAR_RATE=.18,FAR=160;

    private final LongArrayList burning=new LongArrayList();
    private final Air.SurveyClock clock=new Air.SurveyClock();
    private int cursor;

    @Override public String name() {return "veld fire";}
    @Override public double cap() {return 40;}

    @Override public double want(Air.State s) {
        if(clock.changed(s)) {burning.clear();cursor=0;}
        if(burning.size()<HELD&&s.nearby(FynbosContent.FYNBOS_BIOME)) sweep(s);
        double want=0;
        // An out-of-range cache bids zero and never reaches emit. Free its slots here so the sweep can resume.
        for(int i=burning.size()-1;i>=0;i--) {
            var pos=BlockPos.of(burning.getLong(i));
            double d=Math.sqrt(s.distanceSqr(pos.getX()+.5,pos.getY()+.5,pos.getZ()+.5));
            if(d>=FAR) {burning.removeLong(i);continue;}
            want+=d<=Air.CULL?NEAR_RATE:FAR_RATE*Air.fade(d,Air.CULL,FAR);
        }
        return want;
    }

    /** A few dozen columns of the grid round the player, carried on from where the last tick stopped. */
    private void sweep(Air.State s) {
        int side=2*RADIUS/STEP+1,cells=side*side;
        int px=s.player.getBlockX(),pz=s.player.getBlockZ();
        var pos=s.scratch;
        for(int n=0;n<SWEEP;n++) {
            int c=cursor++%cells;
            int x=px-RADIUS+(c%side)*STEP,z=pz-RADIUS+(c/side)*STEP;
            if(!s.level.hasChunkAt(pos.set(x,0,z))) continue;
            int y=org.realisticworldgen.fabric.Heights.top(s.level,Heightmap.Types.WORLD_SURFACE,x,z);
            var state=s.level.getBlockState(pos.set(x,y,z));
            if(!state.is(FynbosContent.ASH)||!state.getValue(FynbosAshBlock.BURNING)) continue;
            long key=pos.asLong();
            if(!burning.contains(key)&&burning.size()<HELD) burning.add(key);
        }
        if(cursor>=cells) cursor=0;
    }

    @Override public void emit(Air.State s,double share) {
        int count=Air.count(s,share);
        var random=s.random;var wind=PlumeWind.velocity(s.windX,s.windZ,1.35);
        for(int i=0;i<count&&!burning.isEmpty();i++) {
            int index=random.nextInt(burning.size());
            var pos=BlockPos.of(burning.getLong(index));
            if(!s.level.hasChunkAt(pos)) {burning.removeLong(index);continue;}
            var state=s.level.getBlockState(pos);
            // The flame has passed on or the chunk has gone: the column comes off the list rather than being drawn.
            if(!state.is(FynbosContent.ASH)||!state.getValue(FynbosAshBlock.BURNING)) {burning.removeLong(index);continue;}
            double x=pos.getX()+random.nextDouble(),z=pos.getZ()+random.nextDouble(),y=pos.getY();
            if(!Air.inSight(s,x,y+1,z)) continue;
            double d=Math.sqrt(s.distanceSqr(x,y,z));
            if(d<=Air.CULL) {
                // Near: the flame low over the ash, and the heavy smoke rolling off it, in roughly two to one.
                if(random.nextInt(3)!=0) Air.draw(s,ParticleTypes.FLAME,x,y+.1+random.nextDouble()*.5,z,0,.02+random.nextDouble()*.03,0);
                else Air.draw(s,ParticleTypes.LARGE_SMOKE,x,y+.5+random.nextDouble(),z,wind.x(),.05,wind.z());
            } else {
                // Far: the column of smoke only, which rises and lingers and is what a burning hillside looks like from the
                // next ridge. Its drift leans with the planet's wind, so a plume stands the way the rain is blowing.
                Air.draw(s,ParticleTypes.CAMPFIRE_COSY_SMOKE,x,y+1,z,wind.x(),.07,wind.z());
            }
        }
    }
}
