package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.planet.PanAction;
import org.realisticworldgen.planet.PanYield;
import org.realisticworldgen.planet.PlacerGold;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RiverFlowSample;
import org.realisticworldgen.planet.Sediment;

/** PS-8. A few loose grains fall back into the gravel when a completed wash leaves visible colour. */
final class GravelWash {
    private GravelWash() {}

    static void show(ServerLevel level,ServerPlayer player,PlanetModel model,BlockPos bed,Vec3 hit,
                     PanYield.Pan pan,PlacerGold.Reading reading) {
        if(!trace(pan,reading)||level.dimension()!=Level.OVERWORLD||player.level()!=level
                ||player.connection==null||!player.isAlive()||player.isSpectator()||player.isHolding(GoldPanContent.HAND_LENS)) return;
        var mode=player.clientInformation().particleStatus();
        if(mode==ParticleStatus.MINIMAL) return;

        // The reach under the wash can cross a drainage boundary. Use the same feeder as the draw.
        int x=bed.getX(),z=bed.getZ(),reach=reading.site().reach(),gravel=Sediment.GRAVEL.ordinal();
        if(reach<0||RiverGold.of(model).cell(x,z)!=reach
                ||!retaining(model.sedimentLoad(reach),model.sedimentCarry(reach),model.deposit(reach),
                model.transport.deposited(gravel,reach),model.transport.carried(gravel,reach))) return;

        // A zero count sends one directed particle. Never force it past the player's settings.
        grains(mode,bed,hit,RiverFlow.sample(level,x,bed.getY()+1,z),
                (px,py,pz,dx,dy,dz)->level.sendParticles(player,AtmosphereContent.STEP_GRAIN,false,false,
                        px,py,pz,0,dx,dy,dz,1));
    }

    static boolean trace(PanYield.Pan pan,PlacerGold.Reading reading) {
        return !pan.find()&&!pan.pannedOut()&&pan.colour()!=PanYield.Colour.NONE
                &&reading!=null&&reading.gold()>=PlacerGold.P_MIN&&reading.trap()==PlacerGold.Trap.STRAIGHT
                &&reading.site().bend()<.15;
    }

    // The reach filled under excess load and retained more gravel than it passed on.
    static boolean retaining(float load,float capacity,float fill,float laid,float passed) {
        return capacity>0&&load>capacity&&fill>0&&passed>=0&&laid>passed;
    }

    @FunctionalInterface interface Grain {void send(double x,double y,double z,double dx,double dy,double dz);}

    static void grains(ParticleStatus mode,BlockPos bed,Vec3 hit,RiverFlowSample flow,Grain grain) {
        int y=bed.getY()+1;
        if(mode==ParticleStatus.MINIMAL||!SalmonReading.moving(flow,y)||flow.minY()!=y
                ||flow.maxY()-bed.getY()>PanAction.MAX_WATER) return;
        // Keep the short arcs on the washed block. GroundParticle samples its tint .2 below birth.
        double x=bed.getX()+Math.clamp(hit.x-bed.getX(),.32,.68);
        double z=bed.getZ()+Math.clamp(hit.z-bed.getZ(),.32,.68);
        double length=Math.hypot(flow.dirX(),flow.dirZ()),dx=flow.dirX()/length,dz=flow.dirZ()/length;
        grain.send(x,y+.18,z,dx*.024,.14,dz*.024);
        if(mode==ParticleStatus.ALL) {
            grain.send(x-.15*dz,y+.12,z+.15*dx,dx*.012,.085,dz*.012);
            grain.send(x+.14*dz,y+.15,z-.14*dx,dx*.018,.115,dz*.018);
        }
    }
}
