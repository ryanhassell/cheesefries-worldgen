package org.realisticworldgen.fabric.mob;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.control.MoveControl;
import net.minecraft.world.phys.Vec3;

/** R349, R333, R319 and every animal of this mod that swims. A move control that goes where it is told, and the water
 *  travel that makes a swimmer swim.
 *
 *  THREE FAULTS, all found by the world smoke ({@code -Psmoke=baitball} and {@code -Psmoke=swimmers}) and none visible
 *  to any census or in-memory test, kept this mod's water animals still or crawling:
 *  <ol>
 *  <li>A GOAL HOLDING MOVE FOR EVER. See {@link BlowGoal#canUse}.</li>
 *  <li>VANILLA'S PATH-ONLY SWIM CONTROL. Vanilla's {@code SmoothSwimmingMoveControl} (the dolphin's) and its fish's
 *      control both move the animal toward its wanted position ONLY WHILE ITS NAVIGATION HAS A PATH IN PROGRESS: their
 *      tick opens with {@code !getNavigation().isDone()} and otherwise zeroes every input. Vanilla's own goals all steer
 *      by pathfinding, so vanilla never notices. This mod's open-water goals -- the whale's road, the rise to blow, the
 *      baitball pass, the floe run, the harrying, the lunge, the salmon's push upstream -- say {@code setWantedPosition}
 *      straight to the move control, which is the cheap and right thing in open water, and every one of them went
 *      nowhere. This class is vanilla's swim, turn for turn, with that one condition taken out and the natural end put in
 *      its place: the animal swims until it is within {@link #ARRIVED} of where it was sent, then waits. A goal that
 *      steers by a path still works as before, because a path sets the wanted position every tick. For an animal whose
 *      control cannot be replaced -- vanilla's own salmon -- {@link #steer} gives the push by hand.</li>
 *  <li>THE CRAWL. {@code LivingEntity}'s own water travel pushes every mob two hundredths of a block a tick at most,
 *      scaled DOWN by the mob's speed when that is under one, and takes a fifth back each tick: whatever its attributes,
 *      nothing swims faster than a zombie wades, and a land animal with a land animal's speed barely moves at all. An
 *      animal that swims overrides its water travel with {@link #swim} (the dolphin's: the push is the speed its control
 *      asked for, the water takes a tenth back), and one that walks the bottom with {@link #walkUnderwater}.</li>
 *  </ol>
 *
 *  THE IN-WATER FACTOR. With {@link #swim}, an animal's top speed in open water is nine times its push, and its push is
 *  its movement speed times the goal's speed modifier times the factor; {@link #factor} turns a top speed a requirement
 *  can reason about -- blocks a tick at a modifier of one -- into that factor, so every swimmer states its speed
 *  plainly.
 *
 *  AMPHIBIOUS. An animal that walks on land and swims in water ({@link #amphibious}) is vanilla's own walking control on
 *  land -- steps, jumps, turning -- and this swim in the water. */
public class SwimControl<T extends Mob> extends MoveControl<T> {
    /** How close is there. */
    public static final double ARRIVED=.35;
    /** The water's drag under {@link #swim}, and what it makes of a push: a top speed of push times this. */
    public static final double DRAG=.9,TOP_PER_PUSH=DRAG/(1-DRAG);
    private final int maxTurnX,maxTurnY;
    private final float inWater,outOfWater;
    private final boolean walks;

    /** A swimmer's control: its in-water factor, and a factor for the moments it is out of the water (a breach, a
     *  stranding), when it can only flop at a fraction of its speed. */
    public SwimControl(T mob,int maxTurnX,int maxTurnY,float inWater,float outOfWater) {
        this(mob,maxTurnX,maxTurnY,inWater,outOfWater,false);
    }
    private SwimControl(T mob,int maxTurnX,int maxTurnY,float inWater,float outOfWater,boolean walks) {
        super(mob);
        this.maxTurnX=maxTurnX;this.maxTurnY=maxTurnY;this.inWater=inWater;this.outOfWater=outOfWater;this.walks=walks;
    }
    /** An animal that walks on land -- vanilla's walking control, unchanged -- and swims in the water. */
    public static <T extends Mob> SwimControl<T> amphibious(T mob,int maxTurnX,int maxTurnY,float inWater) {
        return new SwimControl<>(mob,maxTurnX,maxTurnY,inWater,1,true);
    }
    /** The in-water factor that gives an animal of this movement speed this top speed in open water, in blocks a tick,
     *  at a speed modifier of one, under {@link #swim}. */
    public static float factor(double top,double movementSpeed) {
        return (float)(top/(TOP_PER_PUSH*movementSpeed));
    }

    @Override public void tick() {
        if(walks&&!mob.isInWater()) {super.tick();return;}
        if(operation!=Operation.MOVE_TO) {stopped();return;}
        double xd=wantedX-mob.getX(),yd=wantedY-mob.getY(),zd=wantedZ-mob.getZ();
        double dd=xd*xd+yd*yd+zd*zd;
        if(dd<ARRIVED*ARRIVED) {operation=Operation.WAIT;stopped();return;}
        float yRotD=(float)(Mth.atan2(zd,xd)*Mth.RAD_TO_DEG)-90;
        mob.setYRot(rotlerp(mob.getYRot(),yRotD,maxTurnY));
        mob.yBodyRot=mob.getYRot();mob.yHeadRot=mob.getYRot();
        float speed=(float)(speedModifier*mob.getAttributeValue(Attributes.MOVEMENT_SPEED));
        if(mob.isInWater()) {
            mob.setSpeed(speed*inWater);
            double flat=Math.sqrt(xd*xd+zd*zd);
            if(Math.abs(yd)>1e-5||flat>1e-5) {
                float xRotD=-(float)(Mth.atan2(yd,flat)*Mth.RAD_TO_DEG);
                xRotD=Math.clamp(Mth.wrapDegrees(xRotD),-maxTurnX,maxTurnX);
                mob.setXRot(rotateTowards(mob.getXRot(),xRotD,5));
            }
            // A UNIT input, and the speed is all in setSpeed. Vanilla's swim control puts the speed in BOTH, which for a
            // dolphin (speed 1.2) is harmless because the travel normalises any input longer than one -- and for an
            // animal whose speed is under one squares it: a walrus (.13) got .13 of its own push, an olm (.35) a third.
            float cos=Mth.cos(mob.getXRot()*Mth.DEG_TO_RAD),sin=Mth.sin(mob.getXRot()*Mth.DEG_TO_RAD);
            mob.zza=cos;
            mob.yya=-sin;
        } else {
            float left=Math.abs(Mth.wrapDegrees(mob.getYRot()-yRotD));
            mob.setSpeed(speed*outOfWater*(1-Math.clamp((left-10)/50,0,1)));
        }
    }
    private void stopped() {
        mob.setSpeed(0);mob.setXxa(0);mob.setYya(0);mob.setZza(0);
    }

    // ---------------------------------------------------------------- the water travel

    /** THE SWIM: the dolphin's water travel for any animal. The push is the speed its move control asked for, the water
     *  takes {@link #DRAG} back each tick, and nothing sinks it -- or, for an animal heavier than the water, a small
     *  {@code sink} a tick that its own float (a {@code FloatGoal}, a control's pitch) has to answer. Called from an
     *  animal's {@code travelInWater} override. */
    public static void swim(Mob mob,Vec3 input,double sink) {
        mob.moveRelative(mob.getSpeed(),input);
        mob.move(MoverType.SELF,mob.getDeltaMovement());
        var v=mob.getDeltaMovement().scale(DRAG);
        mob.setDeltaMovement(v.x,v.y-sink,v.z);
    }
    public static void swim(Mob mob,Vec3 input) {swim(mob,input,0);}
    /** R433. THE SWIM, NEVER HEAD FIRST INTO A ROOF. The same swim, and before the move the slice of the body at its eyes
     *  -- the one the game tests for suffocation -- is tried where this tick's rise would put it: if that is inside ice or
     *  rock the rise is taken off and it is held a hair under. The harness watched narwhals under the pack ice press
     *  their heads into it on the way to a point on the underside of the floe, and one drowned in the ice that way. An
     *  animal opts in; the swim above is unchanged for the rest. */
    public static void swimUnderRoof(Mob mob,Vec3 input,double sink) {
        mob.moveRelative(mob.getSpeed(),input);
        var v=mob.getDeltaMovement();
        if(v.y>0) {
            double half=mob.getBbWidth()*.4;
            double eye=mob.getEyeY()+v.y+.05;
            var head=new net.minecraft.world.phys.AABB(mob.getX()-half,eye-1e-3,mob.getZ()-half,mob.getX()+half,eye+1e-3,mob.getZ()+half);
            if(!mob.level().noCollision(mob,head)) mob.setDeltaMovement(v.x,-.01,v.z);
        }
        mob.move(MoverType.SELF,mob.getDeltaMovement());
        var after=mob.getDeltaMovement().scale(DRAG);
        mob.setDeltaMovement(after.x,after.y-sink,after.z);
    }

    /** How much of its walking push an animal keeps on the bottom, how much of its speed the water takes back a tick,
     *  and how hard it is held down: an animal that walks the floor is heavier than the water and does not float up. */
    public static final double FLOOR_GRIP=.6,FLOOR_DRAG=.55,FLOOR_WEIGHT=.02;
    /** THE WALK ALONG THE BOTTOM, for an animal that lives on the floor under the water (the giant isopod). Its walking
     *  control's push, at {@link #FLOOR_GRIP} of what it has on land, against the water's heavy drag, weighed down onto
     *  the floor, and lifted over a step it walks into the way a ladder lifts a player -- a crawler climbs rock. */
    public static void walkUnderwater(Mob mob,Vec3 input) {
        mob.moveRelative((float)FLOOR_GRIP,input);
        mob.move(MoverType.SELF,mob.getDeltaMovement());
        var v=mob.getDeltaMovement();
        double up=mob.horizontalCollision?.12:v.y*.8-FLOOR_WEIGHT;
        mob.setDeltaMovement(v.x*FLOOR_DRAG,up,v.z*FLOOR_DRAG);
    }

    // ---------------------------------------------------------------- the top of the water

    /** One column of blocks for {@link #surfaceAbove(Column,int,int)}: whether a block (by world y) holds water, and the
     *  height of that block's water within it (1 for a full block). Kept as a seam so the column walk is pure. */
    public interface Column {
        boolean water(int y);
        double height(int y);
    }
    /** THE TOP OF THE WATER, as a pure column walk: from block {@code y}, or the block under it when {@code y} holds no
     *  water, up through at most {@code up} more blocks of water, and the top block's own fluid height. Returns
     *  {@link Double#NaN} when neither {@code y} nor {@code y-1} holds water (the animal is not in water at all). */
    public static double surfaceAbove(Column column,int y,int up) {
        int at=y;
        if(!column.water(at)) {
            at--;
            if(!column.water(at)) return Double.NaN;
        }
        for(int i=0;i<up&&column.water(at+1);i++) at++;
        return at+column.height(at);
    }
    /** The top of the water the mob is in, world y: its column from its own block, up to {@code up} blocks of water, not
     *  the sea level, which is only ever right in the open ocean. {@link Double#NaN} when it is not in water. */
    public static double surfaceAbove(Mob mob,int up) {
        var level=mob.level();
        var pos=mob.blockPosition();
        var cursor=new net.minecraft.core.BlockPos.MutableBlockPos();
        return surfaceAbove(new Column() {
            @Override public boolean water(int y) {
                return level.getFluidState(cursor.set(pos.getX(),y,pos.getZ())).is(net.minecraft.tags.FluidTags.WATER);
            }
            @Override public double height(int y) {
                cursor.set(pos.getX(),y,pos.getZ());
                return level.getFluidState(cursor).getHeight(level,cursor);
            }
        },pos.getY(),up);
    }

    // ---------------------------------------------------------------- the look that does not undo the swim

    /** R432. THE FOURTH FAULT, and the one that kept every whale and orca from ever reaching the surface to breathe.
     *  Vanilla's {@code SmoothSwimmingLookControl}, the one the dolphin and every swimmer of this mod looks with, LEVELS
     *  the animal's pitch five degrees a tick whenever its navigation has no path -- and this control pitches it toward
     *  where it is going at five degrees a tick. The look control runs after the move control, so the two cancelled
     *  exactly: a whale sent up to blow by {@link BlowGoal} turned its nose up five degrees and had it put back, every
     *  tick, and swam level at whatever depth it was. Measured in the world smoke by where the top of the box stood
     *  against the surface while the animal said it was blowing: six to eleven blocks UNDER, for an orca that should
     *  have been at the waterline. Nothing looks at an animal's pitch but its model, and until R432 no model drew it.
     *
     *  This is vanilla's look control with that one thing changed: while this move control is steering the animal and
     *  there is no path, the pitch it set is kept. */
    public static class Look extends net.minecraft.world.entity.ai.control.SmoothSwimmingLookControl {
        public Look(Mob mob,int maxYRotFromCenter) {super(mob,maxYRotFromCenter);}
        @Override public void tick() {
            float pitch=mob.getXRot();
            super.tick();
            if(mob.getMoveControl() instanceof SwimControl<?> swim&&swim.hasWanted()&&mob.getNavigation().isDone()
                    &&mob.isInWater()) mob.setXRot(pitch);
        }
    }

    // ---------------------------------------------------------------- steering what cannot be given this control

    /** The push by hand, as a share of the animal's movement speed a tick: with vanilla fish's own travel this gives a
     *  top speed of about a tenth of a block a tick at a modifier of one. */
    public static final double HAND=.02;
    /** Sends ANY swimmer toward a point, whatever its move control. Where the control is this class it is only the
     *  wanted position; where it is vanilla's path-only control -- vanilla's own salmon, which R335 extends and never
     *  replaces -- the wanted position is set for anything that reads it and the push the control would have given is
     *  given by hand, and the fish is turned to face where it is going. Out of the water it does nothing: a fish on a bank
     *  flops, it does not steer. */
    public static void steer(Mob mob,double x,double y,double z,double speed) {
        mob.getMoveControl().setWantedPosition(x,y,z,speed);
        if(mob.getMoveControl() instanceof SwimControl<?>||!mob.isInWater()) return;
        double dx=x-mob.getX(),dy=y-mob.getY(),dz=z-mob.getZ(),d=Math.sqrt(dx*dx+dy*dy+dz*dz);
        if(d<ARRIVED) return;
        double push=HAND*speed*mob.getAttributeValue(Attributes.MOVEMENT_SPEED)/d;
        var v=mob.getDeltaMovement();
        mob.setDeltaMovement(v.x+dx*push,v.y+dy*push,v.z+dz*push);
        double flat=Math.sqrt(dx*dx+dz*dz);
        if(flat>.01) {
            float yaw=(float)(Mth.atan2(dz,dx)*Mth.RAD_TO_DEG)-90;
            mob.setYRot(Mth.rotLerp(.35F,mob.getYRot(),yaw));mob.yBodyRot=mob.getYRot();
        }
    }
}
