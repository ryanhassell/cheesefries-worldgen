package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/** MU-12. Recheck the feet on each movement path. Nothing is attached to a player or a water column. */
public final class LeadBoots {
    private LeadBoots() {}

    // Both the server and the local player simulate travel. Interpolated copies must never accumulate weight.
    private static boolean weighted(Entity entity) {
        if(!(entity instanceof Player p)||p.isSpectator()||p.getAbilities().flying||p.isNoGravity()) return false;
        return active(p.getItemBySlot(EquipmentSlot.FEET).is(LeadContent.BOOTS),p.isInWater(),
                p.canSimulateMovement(),p.isAlive(),p.isPassenger());
    }

    static boolean active(boolean equipped,boolean water,boolean simulates,boolean alive,boolean passenger) {
        return equipped&&water&&simulates&&alive&&!passenger;
    }

    static boolean planted(Entity entity) {
        return weighted(entity)&&footing(entity.onGround(),entity.isSwimming(),entity.getDeltaMovement().y);
    }

    static boolean footing(boolean grounded,boolean swimming,double vy) {
        return grounded&&!swimming&&vy<=0;
    }

    /** Only the result of LivingEntity's water gravity step. Leave drag, bubbles, knockback and bank exits intact. */
    public static Vec3 waterMovement(LivingEntity body,Vec3 movement,Vec3 start) {
        if(!weighted(body)) return movement;
        double lookY=body.isSwimming()?body.getLookAngle().y:0;
        boolean jump=body.isJumping();
        boolean wet=lookY>0&&!jump&&fluidAbove(body,start);
        return movement.add(0,-extraFall(body.isSprinting(),lookY,jump,wet),0);
    }

    // Match Player.travel before movement, including the operation order at block boundaries.
    static BlockPos steeringCell(Vec3 start) {
        return BlockPos.containing(start.x,start.y+1.0-.1,start.z);
    }

    private static boolean fluidAbove(LivingEntity body,Vec3 start) {
        var pos=steeringCell(start);
        var chunk=body.level().getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
        return chunk!=null&&!chunk.getFluidState(pos).isEmpty();
    }

    // Vanilla subtracts .08/16 after drag, except when sprinting. Target .0375 total, just below the .04
    // swim-up impulse. A sprint swimmer can also steer up by .06 * lookY before moving (Player.travel).
    // At the surface with jump released, vanilla skips upward steering altogether.
    static double extraFall(boolean sprinting,double swimLookY,boolean jumping,boolean wet) {
        double steering=(jumping||wet) ? .06*Math.max(0,swimLookY) : 0;
        return (sprinting?.0375:.0325)+steering;
    }
}
