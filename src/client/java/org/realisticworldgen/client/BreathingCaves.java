package org.realisticworldgen.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvents;
import org.realisticworldgen.fabric.AtmosphereContent;
import org.realisticworldgen.fabric.BreathingCavePackets;

/** A pressure-driven breath at large, real solver mouths already loaded around the player. */
public final class BreathingCaves implements AirEffect {
    private static ClientLevel world;
    private static BreathingCavePackets.State state;
    private static long heard,sounded;

    public static void receive(BreathingCavePackets.State packet,ClientLevel level) {
        if(!packet.dimension().equals(level.dimension().identifier().toString())) return;
        if(world!=level) forget();
        world=level;state=packet;heard=level.getGameTime();
    }

    private static boolean fresh(Air.State air) {
        if(world!=air.level) {forget();world=air.level;}
        return state!=null&&air.time-heard<=80;
    }
    private static double strength(Air.State air) {
        if(!fresh(air)) return 0;
        return Math.min(1,Math.abs(state.tendency())/2.5);
    }

    @Override public String name() {return "breathing caves";}
    @Override public double want(Air.State air) {
        if(!fresh(air)) return 0;
        double strength=strength(air);
        double breathing=strength<.12?0:state.mouths().size()*(.12+.30*strength);
        double draught=state==null?0:state.draughts().stream().mapToDouble(d->.12+.48*d.strength()).sum();
        return Math.min(3,breathing+draught);
    }
    @Override public double cap() {return 3;}
    @Override public void emit(Air.State air,double share) {
        boolean exhale=state.tendency()<0;
        var random=air.random;int count=Air.count(air,share);
        for(int i=0;i<count&&(!state.mouths().isEmpty()||!state.draughts().isEmpty());i++) {
            boolean flow=!state.draughts().isEmpty()&&(state.mouths().isEmpty()||random.nextDouble()<draughtShare());
            if(flow) {emitDraught(air,state.draughts().get(random.nextInt(state.draughts().size())));continue;}
            if(state.mouths().isEmpty()) break;
            var mouth=state.mouths().get(random.nextInt(state.mouths().size()));
            if(!air.level.hasChunk(mouth.x()>>4,mouth.z()>>4)) continue;
            if(!air.level.getFluidState(new BlockPos(mouth.x(),mouth.top(),mouth.z())).isEmpty()) continue;
            double dx=mouth.x()+.5-air.player.getX(),dz=mouth.z()+.5-air.player.getZ();
            if(dx*dx+dz*dz>BreathingCavePackets.REACH*BreathingCavePackets.REACH) continue;
            double spread=Math.min(3,mouth.radius()*.65),x=mouth.x()+.5+(random.nextDouble()*2-1)*spread;
            double z=mouth.z()+.5+(random.nextDouble()*2-1)*spread,y=mouth.top()+.3+random.nextDouble()*1.2;
            double vx=(x-(mouth.x()+.5))*.018,vz=(z-(mouth.z()+.5))*.018;
            if(!exhale) {vx=-vx;vz=-vz;}
            Air.draw(air,AtmosphereContent.BREATH,x,y,z,vx,exhale?.025:-.035,vz);
        }
    }
    @Override public void voice(Air.State air) {
        if(!fresh(air)) return;
        double strength=strength(air);
        if(air.time-sounded<=100) return;
        if(!state.draughts().isEmpty()) {
            var flow=state.draughts().get(0);
            double dx=flow.x()+.5-air.player.getX(),dz=flow.z()+.5-air.player.getZ();
            if(dx*dx+dz*dz<=BreathingCavePackets.REACH*BreathingCavePackets.REACH&&air.level.hasChunk(flow.x()>>4,flow.z()>>4)
                    &&air.random.nextDouble()<.018*flow.strength()
                    &&Air.speak(air,SoundEvents.ELYTRA_FLYING,flow.x()+.5,flow.top()+.5,flow.z()+.5,
                    .025F+.055F*flow.strength(),.62F+.15F*flow.strength())) sounded=air.time;
            if(air.time-sounded<=100) return;
        }
        if(strength<.12||state.mouths().isEmpty()) return;
        var mouth=state.mouths().get(0);
        double dx=mouth.x()+.5-air.player.getX(),dz=mouth.z()+.5-air.player.getZ();
        if(dx*dx+dz*dz>BreathingCavePackets.REACH*BreathingCavePackets.REACH||
                !air.level.hasChunk(mouth.x()>>4,mouth.z()>>4)||
                !air.level.getFluidState(new BlockPos(mouth.x(),mouth.top(),mouth.z())).isEmpty()||
                air.random.nextDouble()>=.02*strength) return;
        if(Air.speak(air,SoundEvents.ELYTRA_FLYING,mouth.x()+.5,mouth.top()+.5,mouth.z()+.5,
                (float)(.025+.045*strength),state.tendency()<0?.72F:.58F)) sounded=air.time;
    }
    public static void forget() {world=null;state=null;heard=0;sounded=0;}

    private static double draughtShare() {
        double flow=state.draughts().stream().mapToDouble(d->.12+.48*d.strength()).sum();
        double breath=Math.min(3,state.mouths().size()*(.12+.30*Math.min(1,Math.abs(state.tendency())/2.5)));
        return flow/(flow+breath+1e-9);
    }
    private static void emitDraught(Air.State air,BreathingCavePackets.Draught flow) {
        if(!air.level.hasChunk(flow.x()>>4,flow.z()>>4)) return;
        if(!air.level.getFluidState(new BlockPos(flow.x(),flow.top(),flow.z())).isEmpty()) return;
        double dx=flow.x()+.5-air.player.getX(),dz=flow.z()+.5-air.player.getZ();
        if(dx*dx+dz*dz>BreathingCavePackets.REACH*BreathingCavePackets.REACH) return;
        double spread=.8+1.5*air.random.nextDouble();
        double x=flow.x()+.5+(air.random.nextDouble()*2-1)*spread;
        double z=flow.z()+.5+(air.random.nextDouble()*2-1)*spread;
        double y=flow.top()+.2+air.random.nextDouble()*1.4;
        double speed=.035+.065*flow.strength();
        Air.draw(air,AtmosphereContent.BREATH,x,y,z,flow.vx()*speed,flow.vy()*speed,flow.vz()*speed);
    }
}
