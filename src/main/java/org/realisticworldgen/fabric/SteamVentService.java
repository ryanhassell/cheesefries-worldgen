package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import org.realisticworldgen.planet.SteamVents;
import org.realisticworldgen.planet.VolcanicGas;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** VX-3. Steam vents at fumarole orifices: a player over a blowing vent is thrown up the column, on the clock of {@link
 *  SteamVents}. The vents are the ones the gas field already knows ({@link VolcanicGas.GasChunk#vents}), so the steam
 *  stands where the sulfur chimneys stand. NO block is read and NO block is written: the lift is velocity on the player,
 *  the show is server-sent particles and one sound, and nothing is stored.
 *
 *  Every tick, for each player: the vents of the player's chunk (re-looked-up when the chunk changes or every {@link
 *  #LOOKUP} ticks) are asked how hard they pull at the player's feet. Every {@link #SHOW} ticks the vents of the three by
 *  three chunks round the player puff steam while blowing, wisp thinly before a burst, and hiss as one begins. */
public final class SteamVentService {
    private SteamVentService() {}
    static final int LOOKUP=10,SHOW=4,LOFT_TICKS=100;
    /** Blocks within which a player is shown a vent's steam and hears it. */
    static final double SHOW_REACH=40;

    private static final class Standing {
        long chunk=Long.MIN_VALUE;int checked=Integer.MIN_VALUE;VolcanicGas.GasChunk gas=VolcanicGas.GasChunk.EMPTY;
        int lofted;
    }

    public static void register() {
        Map<UUID,Standing> standing=new HashMap<>();
        ServerTickEvents.END_SERVER_TICK.register(server->{
            int tick=server.getTickCount();
            // A vent two players are near is shown once, not once each.
            var shown=tick%SHOW==0?new java.util.HashSet<java.util.List<Integer>>():null;
            for(ServerPlayer player:server.getPlayerList().getPlayers()) {
                if(!player.isAlive()||player.isSpectator()||player.isPassenger()||player.getAbilities().flying) {
                    standing.remove(player.getUUID());continue;
                }
                if(!(player.level() instanceof ServerLevel level)||!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) {
                    standing.remove(player.getUUID());continue;
                }
                var gas=generator.model().volcanicGas();
                int cx=Math.floorDiv(player.getBlockX(),16),cz=Math.floorDiv(player.getBlockZ(),16);
                long chunk=((long)cx<<32)^(cz&0xFFFFFFFFL);
                var was=standing.computeIfAbsent(player.getUUID(),id->new Standing());
                if(was.chunk!=chunk||tick-was.checked>=LOOKUP) {
                    was.gas=gas.chunk(cx,cz);was.chunk=chunk;was.checked=tick;
                }
                long time=level.getGameTime();
                if(!was.gas.vents().isEmpty()||was.lofted>0) lift(player,was,time);
                if(shown!=null) show(level,player,gas,cx,cz,time,shown);
            }
            if(standing.size()>server.getPlayerList().getPlayerCount()*2)
                standing.keySet().removeIf(id->server.getPlayerList().getPlayer(id)==null);
        });
    }

    /** The pull of the steam under a player's feet, and the cushion of a player it has lofted. */
    private static void lift(ServerPlayer player,Standing was,long time) {
        double target=SteamVents.lift(was.gas.vents(),player.getX(),player.getY(),player.getZ(),time);
        if(target>0) {
            var known=player.getKnownMovement();
            double vy=SteamVents.assist(known.y,target);
            if(vy>known.y+1e-4) {
                player.setDeltaMovement(known.x,vy,known.z);
                player.syncVelocity=true;
                was.lofted=LOFT_TICKS;
            }
        }
        if(was.lofted>0) {
            if(target<=0&&player.onGround()) was.lofted=0;
            else {
                was.lofted--;
                player.fallDistance=SteamVents.cushion(player.fallDistance);
            }
        }
    }

    /** The steam a player sees: puffs up the column while a vent blows, a thin wisp in the half second before. */
    private static void show(ServerLevel level,ServerPlayer player,VolcanicGas gas,int cx,int cz,long time,java.util.Set<java.util.List<Integer>> shown) {
        double reach2=SHOW_REACH*SHOW_REACH;
        var random=level.getRandom();
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            for(var v:gas.chunk(cx+dx,cz+dz).vents()) {
                int bx=(int)Math.floor(v.x()),by=(int)Math.floor(v.y()),bz=(int)Math.floor(v.z());
                // The chunk lists every vent within reach of it; only the chunk the vent stands in shows it, once.
                if(Math.floorDiv(bx,16)!=cx+dx||Math.floorDiv(bz,16)!=cz+dz) continue;
                if(player.distanceToSqr(v.x(),v.y(),v.z())>reach2) continue;
                if(!shown.add(java.util.List.of(bx,by,bz))) continue;
                double through=SteamVents.blowing(bx,by,bz,time);
                if(through>=0) {
                    double strength=SteamVents.strength(through);
                    int puffs=1+(int)Math.round(2*strength);
                    for(int i=0;i<puffs;i++) {
                        // count 0: the offsets are the particle's velocity, scaled by the speed.
                        level.sendParticles(ParticleTypes.CLOUD,v.x()+(random.nextDouble()-.5)*.5,v.y()+.2,v.z()+(random.nextDouble()-.5)*.5,
                                0,(random.nextDouble()-.5)*.08,1,(random.nextDouble()-.5)*.08,.25+.2*strength);
                    }
                    if(SteamVents.into(bx,by,bz,time)<SHOW)
                        level.playSound(null,v.x(),v.y(),v.z(),SoundEvents.GEYSER_ERUPTION_START,SoundSource.BLOCKS,.8f,1.1f+.2f*random.nextFloat());
                } else if(SteamVents.warning(bx,by,bz,time)>0) {
                    level.sendParticles(ParticleTypes.WHITE_SMOKE,v.x(),v.y()+.2,v.z(),0,(random.nextDouble()-.5)*.04,1,(random.nextDouble()-.5)*.04,.05);
                }
            }
        }
    }
}
