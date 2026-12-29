package org.realisticworldgen.fabric.mob;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.animal.fish.AbstractFish;
import net.minecraft.world.entity.animal.fish.Salmon;
import net.minecraft.world.level.LevelReader;
import org.realisticworldgen.fabric.RiverFlow;
import org.realisticworldgen.fabric.SalmonRun;
import org.realisticworldgen.planet.RiverFlowSample;

import java.util.EnumSet;

/** R397. FRY, which are not small adults.
 *
 *  R397 is exact about what comes out of a redd and it is the opposite of what an adult does: "fry that HANG IN THE
 *  SHALLOW SLACK WATER AT THE BANK before DROPPING DOWNSTREAM". An adult salmon on this river is doing one thing --
 *  forcing its way up ({@link SalmonRunGoal}) -- and a fry is doing the two things a fry does, in order, and then it
 *  is finished being a fry.
 *
 *  <h2>The two stages</h2>
 *  <ul>
 *  <li>NURSERY. It works its way to the SHALLOWEST water it can find with the BANK beside it and stays there, barely
 *      moving. That is not a decoration: a fry cannot hold station in a current, so the margins are the only water it
 *      can live in, and a player who looks at the edge of a stream where a redd hatched finds them there. It keeps to
 *      within {@link #NURSERY} blocks of where it came out.</li>
 *  <li>DROP. After {@link #HANGING} ticks it goes down the river -- the direction the water surface FALLS, which is
 *      the same reading {@link SalmonRunGoal} takes upstream -- and it keeps going until it is out of the headwater.
 *      Then the tag comes off and it is an ordinary salmon, which is what a smolt is.</li>
 *  </ul>
 *
 *  It never runs: {@link SalmonRunGoal} refuses any fish carrying the tag, so a fish two minutes out of the gravel
 *  cannot turn round and start leaping at a waterfall.
 *
 *  Nothing is added to the game for this. The fish is vanilla's own salmon at its own SMALL size (R335: never a second
 *  copy of the mob), which is half the length of the default one, and this goal is the other half. */
public final class FryGoal extends Goal {
    /** How far from the nest a fry will go while it is still hanging in the margins. */
    public static final int NURSERY=9;
    /** How long it hangs before it drops, in ticks. About five minutes: long enough that a player who watched a redd
     *  hatch sees the fry in the margin rather than a puff of fish leaving. */
    public static final int HANGING=6000;
    /** How long it spends dropping before it is simply a salmon, and how far ahead it looks for the way down. */
    public static final int DROPPING=2400,LOOK=7;
    /** The deepest water it will hold in, and how often it re-reads where to be. */
    public static final int SHALLOW=2,RESET=60;

    private final AbstractFish fish;
    private BlockPos nursery,want;
    private int age,reset;

    public FryGoal(AbstractFish fish) {
        this.fish=fish;
        setFlags(EnumSet.of(Goal.Flag.MOVE,Goal.Flag.LOOK));
    }

    /** R397's fry, made: vanilla's smallest salmon, tagged, and nothing else changed about it. The tag is what every
     *  other part of the feature reads -- the run goal refuses it, a guarding hen ignores it, and a census can tell a
     *  fish that came out of a redd from one that swam in from the sea. */
    public static void makeFry(AbstractFish fish) {
        if(fish instanceof Salmon salmon)
            ((org.realisticworldgen.mixin.SalmonSizeMixin)(Object)salmon).realisticWorldgen$size(Salmon.Variant.SMALL);
        fish.addTag(SalmonRun.FRY_TAG);
    }
    /** Whether this fish came out of a redd and has not yet dropped out of the nursery. */
    public static boolean isFry(AbstractFish fish) {return fish.entityTags().contains(SalmonRun.FRY_TAG);}

    @Override public boolean canUse() {
        var level=fish.level();
        return !level.isClientSide()&&fish.isInWater()&&isFry(fish);
    }
    @Override public boolean canContinueToUse() {return canUse();}
    @Override public boolean requiresUpdateEveryTick() {return true;}
    @Override public void start() {nursery=fish.blockPosition();want=null;reset=0;}
    @Override public void stop() {fish.getNavigation().stop();want=null;}

    @Override public void tick() {
        var level=(ServerLevel)fish.level();
        if(++age>HANGING+DROPPING) {
            // Grown out of it. The tag comes off and vanilla has its fish back, at whatever size it hatched.
            fish.removeTag(SalmonRun.FRY_TAG);
            return;
        }
        if(--reset<=0) {reset=RESET;want=age<HANGING?margin(level):downstream(level);}
        if(want==null) {
            // Nowhere to be. A fry does not wander: it stops where it is, which is what a fry in slack water does.
            fish.setDeltaMovement(fish.getDeltaMovement().multiply(.55,.6,.55));
            return;
        }
        double speed=age<HANGING?.55:.85;
        // R349: steered by hand as well as told -- vanilla's fish control moves a fish only along a path (SwimControl).
        SwimControl.steer(fish,want.getX()+.5,want.getY()+.5,want.getZ()+.5,speed);
        fish.getLookControl().setLookAt(want.getX()+.5,want.getY()+.5,want.getZ()+.5);
    }

    /** The shallowest water within reach with dry land next to it: the margin, which is the only water a fry can hold
     *  in. Eight rays out from the nest, at most once every {@link #RESET} ticks. */
    private BlockPos margin(ServerLevel level) {
        var from=nursery==null?fish.blockPosition():nursery;
        BlockPos best=null;int shallowest=Integer.MAX_VALUE;
        var cursor=new BlockPos.MutableBlockPos();
        for(int i=0;i<8;i++) {
            double a=i*Math.PI/4;
            for(int r=2;r<=NURSERY;r+=3) {
                int x=from.getX()+(int)Math.round(Math.cos(a)*r),z=from.getZ()+(int)Math.round(Math.sin(a)*r);
                if(!level.hasChunkAt(x,z)) break;
                cursor.set(x,from.getY(),z);
                if(!level.getFluidState(cursor).is(FluidTags.WATER)) continue;
                int depth=0;
                for(int down=0;down<=SHALLOW+1;down++) {
                    cursor.set(x,from.getY()-down,z);
                    if(!level.getFluidState(cursor).is(FluidTags.WATER)) break;
                    depth++;
                }
                if(depth>SHALLOW||depth==0) continue;
                // A bank beside it, which is what makes it a margin rather than a shoal in the middle.
                boolean bank=false;
                for(int[] side:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) {
                    cursor.set(x+side[0],from.getY(),z+side[1]);
                    if(!level.getFluidState(cursor).is(FluidTags.WATER)&&!level.getBlockState(cursor).isAir()) {bank=true;break;}
                }
                if(!bank||depth>=shallowest) continue;
                shallowest=depth;best=new BlockPos(x,from.getY(),z);
            }
        }
        return best;
    }

    /** A lower reach still leads. On a level tread the river decides which way is down. */
    private BlockPos downstream(ServerLevel level) {
        var planet=MobSpawns.planet(level);
        if(planet==null) return null;
        var from=fish.blockPosition();
        if(!level.hasChunkAt(from)) return null;
        var flow=RiverFlow.sample(level,from.getX(),from.getY(),from.getZ());
        return downstream(level,from,flow,(x,z)->{
            var column=planet.column(x,z);
            return column.channelDistance()<SalmonRun.CHANNEL?column.riverWater():Double.NaN;
        });
    }

    @FunctionalInterface interface Surface {double at(int x,int z);}

    static BlockPos downstream(LevelReader level,BlockPos from,RiverFlowSample flow,Surface river) {
        double best=river.at(from.getX(),from.getZ());
        // At a nursery beyond the mapped edge a fall below the fish is still a safe direction.
        if(!Double.isFinite(best)) best=from.getY();
        boolean directed=flow!=null&&flow.speed()>.002F&&from.getY()>=flow.minY()&&from.getY()<=flow.maxY();
        double alignment=0;
        BlockPos found=null;
        for(int i=0;i<8;i++) {
            double a=i*Math.PI/4;
            int dx=(int)Math.round(Math.cos(a)*LOOK),dz=(int)Math.round(Math.sin(a)*LOOK);
            int x=from.getX()+dx,z=from.getZ()+dz;
            if(!level.hasChunkAt(x,z)) continue;
            double water=river.at(x,z);
            if(!Double.isFinite(water)||water>best) continue;
            double along=directed?(dx*flow.dirX()+dz*flow.dirZ())/Math.hypot(dx,dz):0;
            if(water==best&&along<=alignment) continue;
            int y=(int)Math.floor(Math.min(water,from.getY()+1));
            var candidate=new BlockPos(x,y,z);
            if(!SalmonRun.swimWater(level.getBlockState(candidate))) continue;
            best=water;alignment=along;found=candidate;
        }
        return found;
    }
}
