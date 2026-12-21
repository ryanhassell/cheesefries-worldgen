package org.realisticworldgen.fabric.mob;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.EnumSet;

/** R433. THE TWO THINGS NO ANIMAL MAY DO: walk off a drop it would not survive, and drown where it could have swum up.
 *
 *  Neither is a behaviour, and so neither belongs to a species: an otter and a crab and a pelican are all equally wrong
 *  lying dead at the bottom of a cliff or of a pond. So they are asked here, once, by everything that chooses where an
 *  animal goes -- a flight's escape, a forage, a drink -- and by the one goal that overrides every other:
 *  <ul>
 *  <li>{@link #lethal}: whether standing at a place means a fall it would not walk away from -- deeper than its own safe
 *      fall (a mob that takes no fall damage has none), into lava, or into nothing -- and not into water, which breaks a
 *      fall. A target that fails this is never chosen; the pathfinder's own fall limit keeps the way to it safe.</li>
 *  <li>{@link Surface}: short of air under water ({@link Mind#drowning}), up and out -- to the nearest air it can put its
 *      head into, a shore or the open surface -- before anything else, even a threat, because a threat might kill it and
 *      the water will. The pelican the harness watched drown seven times sat under the sea on a beach it had been put
 *      on, loafing.</li>
 *  </ul>
 *  Cheap: a column read down from a chosen target, a few dozen at most; and a shell search for air only while it is
 *  actually drowning. */
public final class Safety {
    private Safety() {}

    /** How far down a target's column is read for its floor. */
    static final int DEEPEST=24;

    /** Whether an animal standing at this place would have fallen further than it survives to get there, or would be
     *  standing over lava or nothing. */
    public static boolean lethal(Mob mob,Vec3 at) {
        if(at==null) return true;
        var level=mob.level();
        var cursor=BlockPos.containing(at.x,at.y+.01,at.z).mutable();
        int safe=safeFall(mob);
        for(int drop=0;drop<=DEEPEST;drop++) {
            if(cursor.getY()<=level.getMinY()) return true;
            var state=level.getBlockState(cursor);
            var fluid=state.getFluidState();
            if(fluid.is(FluidTags.LAVA)) return true;
            // Powder snow is a pit it sinks into and freezes in: the harness watched an ibex grazing a snowy grove
            // take seven freezing hurts in it.
            if(state.is(net.minecraft.world.level.block.Blocks.POWDER_SNOW)) return true;
            if(fluid.is(FluidTags.WATER)) return false;
            if(!state.getCollisionShape(level,cursor).isEmpty()) return drop-1>safe;
            cursor.move(0,-1,0);
        }
        return true;
    }
    /** Whether standing on or in a block hurts: a cactus, a berry bush, magma, fire, powder snow. What a bird must not
     *  land on and an animal must not graze beside. */
    public static boolean hurts(net.minecraft.world.level.block.state.BlockState state) {
        return state.is(net.minecraft.world.level.block.Blocks.CACTUS)||state.is(net.minecraft.world.level.block.Blocks.SWEET_BERRY_BUSH)
                ||state.is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK)||state.is(net.minecraft.tags.BlockTags.FIRE)
                ||state.is(net.minecraft.world.level.block.Blocks.POWDER_SNOW)||state.is(net.minecraft.world.level.block.Blocks.WITHER_ROSE);
    }
    /** What the pathfinder may send it over. Vanilla walks a mob onto the TOP of powder snow at no cost at all -- a
     *  node "on top of" it is free -- and a mob that is not light enough to stand on it sinks in and freezes: the
     *  harness traced an ibex, grazing and following its herd across a snowy grove, taking fifteen freezing hurts
     *  that way. An animal with a mind is told not to, unless it is one the game lets walk on powder snow. */
    public static void pathing(Mob mob) {
        if(mob.is(net.minecraft.tags.EntityTypeTags.POWDER_SNOW_WALKABLE_MOBS)) return;
        mob.setPathfindingMalus(net.minecraft.world.level.pathfinder.PathType.ON_TOP_OF_POWDER_SNOW,-1);
    }
    /** How far it can drop and walk away: what its mind's profile says (an ibex or a squirrel takes no fall damage at
     *  all), and the game's own figure for a mob where it says nothing. */
    static int safeFall(Mob mob) {
        if(Mind.of(mob) instanceof Mind mind&&mind.profile.falls>=0) return mind.profile.falls;
        return Math.max(2,mob.getMaxFallDistance());
    }

    /** The nearest block of air it can put its head into from where it is under water: straight up if the water opens
     *  over it, else the nearest column within reach whose water is open to the sky or that has a bank to climb out on. */
    public static Vec3 air(Mob mob,int reach) {
        Level level=mob.level();
        return air(level,mob.blockPosition(),reach,(x,z)->ready(level,x,z));
    }

    private static BlockGetter ready(Level level,int x,int z) {
        // A full ticket alone does not mean the column is ready to read.
        return level.hasChunk(x,z)?level.getChunkSource().getChunkNow(x,z):null;
    }

    @FunctionalInterface interface AirChunks {BlockGetter get(int x,int z);}

    static Vec3 air(BlockGetter level,BlockPos from,int reach,AirChunks chunks) {
        // Cache misses as well as hits for this search only. Both normal reaches fit in nine chunks.
        var nearby=new BlockGetter[9];
        int checked=0;
        var cursor=new BlockPos.MutableBlockPos();
        for(int r=0;r<=reach;r++) {
            for(int dx=-r;dx<=r;dx++) for(int dz=-r;dz<=r;dz++) {
                if(r>0&&Math.max(Math.abs(dx),Math.abs(dz))!=r) continue;
                int x=from.getX()+dx,z=from.getZ()+dz;
                int cx=x>>4,cz=z>>4;
                int ox=cx-(from.getX()>>4),oz=cz-(from.getZ()>>4);
                BlockGetter chunk;
                if(ox< -1||ox>1||oz< -1||oz>1) chunk=chunks.get(cx,cz);
                else {
                    int i=(oz+1)*3+ox+1;
                    if((checked&(1<<i))==0) {
                        nearby[i]=chunks.get(cx,cz);
                        checked|=1<<i;
                    }
                    chunk=nearby[i];
                }
                if(chunk==null) continue;
                for(int dy=0;dy<=8;dy++) {
                    cursor.set(x,from.getY()+dy,z);
                    var state=chunk.getBlockState(cursor);
                    if(state.getFluidState().is(FluidTags.WATER)) continue;
                    if(!state.getCollisionShape(level,cursor).isEmpty()) break;
                    // Air over water or over a bank: somewhere a head goes up into.
                    var above=cursor.above();
                    if(chunk.getBlockState(above).getCollisionShape(level,above).isEmpty())
                        return new Vec3(cursor.getX()+.5,cursor.getY(),cursor.getZ()+.5);
                    break;
                }
            }
        }
        return null;
    }

    /** UP AND OUT, over everything. Held for the animal's mind by {@link Mind#drowning}; it swims for the air it found,
     *  and pushes up as a swimmer does, until its head is out. */
    public static final class Surface extends Goal {
        private final PathfinderMob mob;private final Mind mind;private final double speed;
        private Vec3 to;private int ran;
        public Surface(PathfinderMob mob,Mind mind,double speed) {
            this.mob=mob;this.mind=mind;this.speed=speed;
            setFlags(EnumSet.of(Flag.MOVE,Flag.JUMP,Flag.LOOK));
        }
        @Override public boolean canUse() {return mind.drowning();}
        @Override public boolean canContinueToUse() {return mob.isUnderWater()&&ran<600;}
        @Override public boolean requiresUpdateEveryTick() {return true;}
        @Override public void start() {ran=0;to=air(mob,10);go();}
        private void go() {
            if(to==null) mob.getNavigation().stop();
            else mob.getNavigation().moveTo(to.x,to.y,to.z,speed);
        }
        private boolean lostTarget() {
            if(to==null) return false;
            int x=SectionPos.blockToSectionCoord(to.x),z=SectionPos.blockToSectionCoord(to.z);
            var here=mob.blockPosition();
            return (x!=(here.getX()>>4)||z!=(here.getZ()>>4))&&ready(mob.level(),x,z)==null;
        }
        @Override public void stop() {mob.getNavigation().stop();to=null;}
        @Override public void tick() {
            ran++;
            if(ran%20==0||lostTarget()) {to=air(mob,10);go();}
            if(to!=null) {
                mob.getLookControl().setLookAt(to.x,to.y,to.z);
                // The push a swimmer makes toward the air: up, and a little toward it, whatever the path says.
                var d=to.subtract(mob.position());
                double flat=Math.max(.5,Math.hypot(d.x,d.z));
                mob.setDeltaMovement(mob.getDeltaMovement().add(d.x/flat*.02,.045,d.z/flat*.02));
            } else mob.setDeltaMovement(mob.getDeltaMovement().add(0,.045,0));
            if(mob.isInWater()) mob.getJumpControl().jump();
        }
    }

    /** UP AND OUT OF THE GAS (VOLCANOES-V2 2.16). Held for the animal's mind by {@link Mind#choking}: its air is under 60 %
     *  of the bar in volcanic gas, so it runs uphill to the nearest ground whose air is clean, over everything else, exactly
     *  as {@link Surface} does for water. The pathfinder will not enter the gas (it reads as damaging), so a way out from
     *  inside a pool may not exist as a path: the animal is then driven straight at the place by its move control. */
    public static final class Choke extends Goal {
        private final PathfinderMob mob;private final Mind mind;private final double speed;
        private Vec3 to;private int ran;
        public Choke(PathfinderMob mob,Mind mind,double speed) {
            this.mob=mob;this.mind=mind;this.speed=speed;
            setFlags(EnumSet.of(Flag.MOVE,Flag.JUMP,Flag.LOOK));
        }
        @Override public boolean canUse() {return mind.choking();}
        @Override public boolean canContinueToUse() {return mind.choking()&&ran<400;}
        @Override public boolean requiresUpdateEveryTick() {return true;}
        @Override public void start() {ran=0;to=refuge(mob);}
        @Override public void stop() {mob.getNavigation().stop();to=null;}
        @Override public void tick() {
            ran++;
            if(to==null||ran%20==0) to=refuge(mob);
            if(to==null) return;
            mob.getLookControl().setLookAt(to.x,to.y,to.z);
            if(ran%10==1||mob.getNavigation().isDone()) mob.getNavigation().moveTo(to.x,to.y,to.z,speed);
            if(mob.getNavigation().isDone()) mob.getMoveControl().setWantedPosition(to.x,to.y,to.z,speed);
            if(mob.horizontalCollision&&mob.onGround()) mob.getJumpControl().jump();
        }
    }

    /** The place a choking animal runs for: of sixteen bearings and six distances out to 24 blocks, the one whose ground has
     *  clean air at head height that climbs the most (a descent is never wanted: the gas lies in the low ground), nearer
     *  first. Null when there is none (the animal then stays and chokes, as it would in the world). */
    public static Vec3 refuge(Mob mob) {
        var gas=org.realisticworldgen.fabric.VolcanicGasMobs.gasOf(mob.level());
        if(gas==null) return null;
        var level=mob.level();
        Vec3 best=null;double bestScore=-1e9;
        double eye=mob.getEyeHeight();
        for(int k=0;k<16;k++) {
            double a=k*Math.PI/8+(mob.getId()%7)*.05;
            for(int r=4;r<=24;r+=4) {
                int x=(int)Math.floor(mob.getX()+Math.cos(a)*r),z=(int)Math.floor(mob.getZ()+Math.sin(a)*r);
                int y=org.realisticworldgen.fabric.Heights.free(level,net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);
                if(level.getFluidState(new BlockPos(x,y-1,z)).is(FluidTags.WATER)) continue;
                if(org.realisticworldgen.fabric.VolcanicGasMobs.refusesSpawn(org.realisticworldgen.fabric.VolcanoUnrest.concentration(level,gas,x,y+eye,z))) continue;
                double score=(y-mob.getY())*1.0-r*.15;
                if(score>bestScore) {bestScore=score;best=new Vec3(x+.5,y,z+.5);}
            }
        }
        return best;
    }
}
