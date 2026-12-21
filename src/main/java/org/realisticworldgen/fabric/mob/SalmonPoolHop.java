package org.realisticworldgen.fabric.mob;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.fabric.SalmonRun;

/** RL-20. A fish in a holding pool noses up, clears the surface and settles back to its resting depth.
 *  Independent of the obstacle leap states, which spend vigour, record hotspots and can split a shoal. */
final class SalmonPoolHop {
    static final int LIMIT=48;
    static final double RISE=.14,LIFT=.34;
    private final double surface,restY;
    private final Vec3 origin;
    private long lastTick;
    private int age;
    private boolean launched,airborne;

    private SalmonPoolHop(double surface,Vec3 origin) {
        this.surface=surface;
        this.origin=origin;
        this.restY=origin.y;
    }

    static boolean window(int timer,double current,Vec3 velocity) {
        return !SalmonRunGoal.restProbeWindow(timer)&&current<=SalmonSwim.HARD
                &&velocity.horizontalDistanceSqr()<=.09*.09&&Math.abs(velocity.y)<.10;
    }

    /** Called only on the rare roll. Two-deep, flat landing water and two clear blocks for the arc.
     *  Include the whole body and a block of drift in every direction, even across chunk boundaries. */
    static SalmonPoolHop open(LevelReader level,AABB body) {
        if(body.getXsize()>1.5||body.getZsize()>1.5||body.getYsize()>.8) return null;
        var lo=BlockPos.containing(body.minX-1,body.minY,body.minZ-1);
        var hi=BlockPos.containing(body.maxX+1,body.minY,body.maxZ+1);
        if(!level.hasChunksAt(lo,hi)) return null;
        var top=BlockPos.containing(body.getBottomCenter());
        if(!SalmonRun.swimWater(level.getBlockState(top))) return null;
        for(int i=0;i<2&&SalmonRun.swimWater(level.getBlockState(top.above()));i++) top=top.above();
        double y=top.getY()+level.getFluidState(top).getOwnHeight();
        if(y<=body.minY||y-body.minY>2.75) return null;
        for(var p:BlockPos.betweenClosed(lo.atY(top.getY()),hi.atY(top.getY()))) {
            var water=level.getBlockState(p);
            if(!water.is(Blocks.WATER)||!water.getFluidState().isSource()
                    ||!SalmonRun.swimWater(level.getBlockState(p.below()))
                    ||lo.getY()<p.getY()-1&&!SalmonRun.swimWater(level.getBlockState(p.below(2)))
                    ||!level.getBlockState(p.above()).isAir()||!level.getBlockState(p.above(2)).isAir()) return null;
        }
        return new SalmonPoolHop(y,body.getBottomCenter());
    }

    // The checked landing corridor belongs to one uninterrupted visit to this pool.
    boolean inPool(Vec3 here,long tick) {
        boolean fresh=age==0||tick==lastTick+1;
        lastTick=tick;
        double x=here.x-origin.x,z=here.z-origin.z;
        return fresh&&x*x+z*z<=1&&here.y>=restY-.5&&here.y<surface+1.4;
    }

    enum Motion {RISE,LIFT,ARC,SETTLE,LAND,DONE}

    double settle(double y) {return Math.clamp((restY-y)*.65,-.16,.10);}

    Motion move(double y,double vy,boolean wet,boolean blocked) {
        if(++age>LIMIT||blocked||!wet&&y<surface-.45) return Motion.DONE;
        if(!launched) {
            if(!wet) return Motion.DONE;
            if(y<surface-.55) return Motion.RISE;
            launched=true;
            return Motion.LIFT;
        }
        if(!wet) airborne=true;
        else if(airborne) return Math.abs(y-restY)>.05?Motion.SETTLE:Motion.LAND;
        else if(vy<=0) return Motion.DONE;
        return Motion.ARC;
    }
}
