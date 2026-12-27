package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** A momentary reflection on a visible face, sent only to the inspecting player. */
public final class LensCue {
    private LensCue() {}

    /** These describe evidence, never an ore identity, hidden location or predicted yield. */
    public enum Tier {
        NEUTRAL(1,.38f), TRACE(2,.44f), CLEAR(3,.50f), RICH(5,.56f);

        final int points;
        final DustParticleOptions dust;
        Tier(int points,float size) {
            this.points=points;
            this.dust=new DustParticleOptions(0xE6D7B3,size);
        }
    }

    /** Call after item, permission and cooldown checks. The server chooses the face and contact point. */
    public static boolean show(ServerPlayer player,BlockPos pos,Tier tier) {
        if(player==null||pos==null||tier==null||player.connection==null||player.isSpectator()||!player.isAlive())
            return false;
        var hit=first(pos,player.pick(player.blockInteractionRange(),1f,false));
        return hit!=null&&emit(player,hit,tier);
    }

    static BlockHitResult first(BlockPos pos,HitResult hit) {
        return hit instanceof BlockHitResult b&&b.getType()==HitResult.Type.BLOCK&&pos.equals(b.getBlockPos())
                &&!b.isInside()&&!b.isWorldBorderHit()?b:null;
    }

    // The centre uses the actual ray hit, including thin shapes. Each additional mote has its own
    // short-range visibility check against the very same face. No scatter into nearby blocks.
    static boolean emit(ServerPlayer player,BlockHitResult hit,Tier tier) {
        if(player.connection==null||player.isSpectator()||!player.isAlive()) return false;
        var eye=player.getEyePosition();
        var level=player.level();
        boolean sent=false;
        for(int i=0;i<tier.points;i++) {
            var surface=hit;
            if(i>0) {
                var target=target(hit,i);
                var other=level.clip(new ClipContext(eye,target,ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,player));
                if(!sameFace(hit,other)) continue;
                surface=other;
            }
            var at=glint(eye,surface);
            if(at!=null) sent|=level.sendParticles(player,tier.dust,false,false,at.x,at.y,at.z,1,0,0,0,0);
        }
        return sent;
    }

    static Vec3 target(BlockHitResult hit,int index) {
        var face=hit.getDirection();
        double u=switch(index) {case 1 -> -.072;case 2 -> .067;case 3 -> -.025;default -> .034;};
        double v=switch(index) {case 1 -> .034;case 2 -> -.027;case 3 -> -.079;default -> .077;};
        var contact=hit.getLocation();
        var probe=switch(face.getAxis()) {
            case X -> contact.add(0,v,u);
            case Y -> contact.add(u,0,v);
            case Z -> contact.add(u,v,0);
        };
        var pos=hit.getBlockPos();
        return new Vec3(inset(probe.x-face.getStepX()*.025,pos.getX()),
                inset(probe.y-face.getStepY()*.025,pos.getY()),inset(probe.z-face.getStepZ()*.025,pos.getZ()));
    }

    private static double inset(double value,int cell) {return Math.clamp(value,cell+.005,cell+.995);}

    static boolean sameFace(BlockHitResult hit,BlockHitResult other) {
        return first(hit.getBlockPos(),other)!=null&&hit.getDirection()==other.getDirection()
                &&hit.getLocation().distanceToSqr(other.getLocation())<=.12*.12;
    }

    static Vec3 glint(Vec3 eye,BlockHitResult hit) {
        var at=hit.getLocation();
        var toward=eye.subtract(at);
        double distance=toward.length();
        if(!Double.isFinite(distance)||distance<.10||toward.dot(hit.getDirection().getUnitVec3())<=0)
            return null;
        // Pull the centre just off the surface along its proven clear line to the eye.
        return at.add(toward.scale(.035/distance));
    }
}
