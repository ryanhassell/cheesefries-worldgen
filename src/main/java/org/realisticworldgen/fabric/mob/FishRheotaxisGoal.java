package org.realisticworldgen.fabric.mob;

import java.util.EnumSet;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.animal.fish.AbstractFish;
import net.minecraft.world.entity.animal.fish.Cod;
import net.minecraft.world.entity.animal.fish.Salmon;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.fabric.RiverFlow;

/**
 * Rheotaxis (RIVER-LIFE 3.10, QoL): a salmon or cod in river water with nothing else to do turns its nose upstream, like every
 * river fish does. A small goal at priority 6 that takes LOOK only, so it never stops a swim, and yields to the run goal
 * (which holds LOOK itself and faces upstream in its own stages). One lookup every 20 ticks; the turn itself is a yaw lerp.
 */
public final class FishRheotaxisGoal extends Goal {
    /** How often the river is read, in ticks, and the weakest current a fish turns for (blocks per tick). */
    public static final int RECHECK=20;
    public static final double MIN_CURRENT=.01;

    private final AbstractFish fish;
    private int recheck;
    private boolean riverHere;
    private float yaw;

    public FishRheotaxisGoal(AbstractFish fish) {
        this.fish=fish;
        setFlags(EnumSet.of(Goal.Flag.LOOK));
    }

    /** The yaw of a fish facing against the water velocity (u.x, u.z): its direction is -u. */
    public static float upstreamYaw(double ux,double uz) {
        return (float)(Mth.atan2(-uz,-ux)*Mth.RAD_TO_DEG)-90;
    }

    @Override public boolean canUse() {
        if(!(fish instanceof Salmon||fish instanceof Cod)) return false;
        var level=fish.level();
        if(level.isClientSide()||!fish.isInWater()||fish.getMoveControl().hasWanted()) return false;
        if(--recheck<=0) {
            recheck=RECHECK;
            Vec3 u=RiverFlow.velocity(level,fish.blockPosition());
            riverHere=u!=null&&Math.hypot(u.x,u.z)>=MIN_CURRENT;
            if(riverHere) yaw=upstreamYaw(u.x,u.z);
        }
        return riverHere;
    }

    @Override public boolean canContinueToUse() {return canUse();}

    @Override public boolean requiresUpdateEveryTick() {return true;}

    @Override public void tick() {
        fish.setYRot(Mth.rotLerp(.12F,fish.getYRot(),yaw));
        fish.yBodyRot=fish.getYRot();
    }
}
