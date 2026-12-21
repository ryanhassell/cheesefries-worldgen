package org.realisticworldgen.fabric.mob;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.fabric.SalmonRun;

/** R397. Turn, dart from the mound, displace one rival, then settle over the eggs again.
 * Only an active guard has a warning. No entity references are kept across ticks. */
record SalmonReddWarning(int rivalId,Vec3 origin,float heading,long start) {
    static final int DRIVE=7,LAST=15;
    record Step(float yaw,Vec3 motion,Vec3 shove) {}

    static boolean near(Vec3 at,Vec3 other) {
        double d=at.distanceToSqr(other);
        return d<=SalmonRunGoal.SHOVE*SalmonRunGoal.SHOVE&&Math.abs(at.y-other.y)<=.65
                &&at.subtract(other).horizontalDistanceSqr()>.01;
    }

    /** Test the whole short lane, including the rival's exit. Neither a bank nor a
     * waterlogged wall can transmit a warning. Only probe blocks after a loaded check. */
    static boolean clear(LevelReader level,AABB lane) {
        if(lane.getXsize()>4.5||lane.getZsize()>4.5||lane.getYsize()>1.6)return false;
        var lo=BlockPos.containing(lane.minX,lane.minY,lane.minZ);
        var hi=BlockPos.containing(lane.maxX,lane.maxY,lane.maxZ);
        if(!level.hasChunksAt(lo,hi))return false;
        for(var pos:BlockPos.betweenClosed(lo,hi))
            if(!SalmonRun.swimWater(level.getBlockState(pos)))return false;
        return true;
    }

    Step step(LevelReader level,AABB body,AABB rival,float yaw,long now) {
        long age=now-start;
        var at=body.getBottomCenter();
        if(age<0||age>LAST||at.distanceToSqr(origin)>.85*.85)return null;
        if(age>DRIVE) {
            var back=origin.subtract(at).multiply(1,0,1);
            if(!clear(level,body.expandTowards(back)))return null;
            return new Step(Mth.approachDegrees(yaw,heading,25),back.scale(Math.min(1,.10/Math.max(.001,back.length()))),Vec3.ZERO);
        }
        if(rival==null||!near(at,rival.getBottomCenter()))return null;
        var d=rival.getBottomCenter().subtract(at).multiply(1,0,1);
        var direction=d.normalize();
        var lane=body.minmax(rival.expandTowards(direction.scale(.55)));
        if(!clear(level,lane))return null;
        float target=(float)(Mth.atan2(d.z,d.x)*Mth.RAD_TO_DEG)-90;
        float turn=Mth.approachDegrees(yaw,target,32);
        boolean facing=Math.abs(Mth.wrapDegrees(target-turn))<25;
        double gap=d.length()-(body.getXsize()+rival.getXsize())*.5;
        double speed=age>=3&&age<DRIVE&&facing?Math.clamp(gap-.08,0,.115):0;
        Vec3 shove=age==DRIVE&&facing&&gap<=1?direction.scale(.18):Vec3.ZERO;
        return new Step(turn,direction.scale(speed),shove);
    }
}
