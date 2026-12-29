package org.realisticworldgen.fabric;

import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.realisticworldgen.planet.RiverFlowSample;
import org.realisticworldgen.planet.SalmonRuns;

/** A local, survival-accessible reading of run water. Only a witnessed launch in the existing
 *  RL-20 ring counts as activity. The route itself says nothing about fish being present. */
final class SalmonReading {
    private SalmonReading() {}

    static final String KEY="message.realistic_worldgen.salmon_run.";
    static final int RECENT=600;
    private static final int RANGE=20;
    // Server thread only. Neither a hook nor a level is retained by the value.
    private static final WeakHashMap<ServerPlayer,Cast> CASTS=new WeakHashMap<>();

    // A wet hook can still be on the thin lip above the run. Remember a miss only
    // in that block. Only an actual reading consumes the cast and starts the cooldown.
    record Cast(int id,int tick,BlockPos missedAt) {
        boolean blocks(int nextId,int now,BlockPos at) {
            if(missedAt!=null) return id==nextId&&missedAt.equals(at);
            return id==nextId||(now-tick>=0&&now-tick<60);
        }
    }

    /** Called only while crouched with a line out. Never touches the hook clocks or bait. */
    static void tick(ServerPlayer player) {
        var hook=player.fishing;
        if(hook==null||hook.tickCount%5!=0||!player.isAlive()||player.isSpectator()
                ||!hook.isAlive()||!hook.isInWater()||hook.getHookedIn()!=null
                ||hook.level()!=player.level()||hook.getPlayerOwner()!=player
                ||!(hook.level() instanceof ServerLevel level)) return;
        var last=CASTS.get(player);
        var at=hook.blockPosition();
        if(last!=null&&last.blocks(hook.getId(),player.tickCount,at)) return;
        if(!level.hasChunkAt(at)) return;
        // A dropped flow tile may still be in preparation when the float lands.
        boolean pending=RiverFlowField.preparing(level,at.getX()>>4,at.getZ()>>4);
        var flow=RiverFlow.sample(level,at.getX(),at.getY(),at.getZ());
        if(pending&&flow==null) return;
        boolean readable=moving(flow,at.getY())&&SalmonRun.swimWater(level.getBlockState(at))
                &&SalmonRun.inRunChannel(level,at);
        CASTS.put(player,new Cast(hook.getId(),player.tickCount,readable?null:at.immutable()));
        if(!readable) return;
        var leap=latest(level,level.getGameTime(),at,player.blockPosition());
        float share=leap==null&&SupplementalSpawns.stock(level)?SalmonRun.season(level,at):0;
        player.sendOverlayMessage(message(flow,player.blockPosition(),leap,share));
    }

    static boolean moving(RiverFlowSample flow,int y) {
        // The visual lip extends two blocks above maxY. A line in a raised pool is not a run.
        return flow!=null&&y>=flow.minY()&&y<=flow.maxY()&&Float.isFinite(flow.speed())&&flow.speed()>.002F
                &&Float.isFinite(flow.dirX())&&Float.isFinite(flow.dirZ())&&Math.hypot(flow.dirX(),flow.dirZ())>=.5;
    }

    /** The newest launch close to both ends of this line, never a distant player's fishing spot.
     *  Use positions in the current physical world image, not a wrapped copy of the river. */
    static BlockPos latest(Object level,long now,BlockPos hook,BlockPos angler) {
        var recent=SalmonRunHotspots.recent(level,now);
        for(int i=recent.size()-1;i>=0;i--) {
            var leap=recent.get(i);
            if(now-leap.time()>=RECENT) continue;
            var pos=BlockPos.of(leap.pos());
            if(pos.distSqr(hook)<=RANGE*RANGE&&pos.distSqr(angler)<=RANGE*RANGE) return pos;
        }
        return null;
    }

    private static Component compass(double x,double z) {
        return Component.translatable(KEY+PlanetCommands.direction(x,z));
    }

    static Component message(RiverFlowSample flow,BlockPos angler,BlockPos leap,float share) {
        var up=compass(-flow.dirX(),-flow.dirZ());
        if(leap!=null) {
            int dx=leap.getX()-angler.getX(),dz=leap.getZ()-angler.getZ();
            if(dx*dx+dz*dz<4) return Component.translatable(KEY+"near",up);
            return Component.translatable(KEY+"leap",up,compass(dx,dz));
        }
        String timing=share>=.9F?"peak":share>=SalmonRuns.THIN?"seasonal":"route";
        return Component.translatable(KEY+timing,up);
    }
}
