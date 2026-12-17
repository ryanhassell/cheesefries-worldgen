package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.effect.MobEffectUtil;
import org.realisticworldgen.planet.VolcanicGas;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** VOLCANOES-V2 2.16, the harm: the volcanic gas takes a player's breath exactly as water does, through the shared
 *  {@link Breath} rule, and the bubble bar is the warning and the clock. Players here every tick, mobs in {@link VolcanicGasMobs} every few; no block is read and
 *  no block is written.
 *
 *  Read at the EYES, so wading the edge of a pool does nothing and crouching into it does. The column's {@link
 *  VolcanicGas.GasChunk} is looked up every {@link #LOOKUP} ticks or when the player changes column; the concentration
 *  itself is read against it every tick, so stepping up out of the gas stops the drain at once. Creative and spectator
 *  players are immune, and so is anything that breathes underwater. A player whose eyes are under water is the water's
 *  business, not this one's. Gear never protects ({@link Breath#EFFECTS_PROTECT}). */
public final class VolcanicGasService {
    private VolcanicGasService() {}
    /** The damage type: copied from drowning, so armour, knockback and the wither treat it as drowning, with its own death
     *  message ("choked on volcanic gas"). */
    public static final ResourceKey<DamageType> DAMAGE_TYPE=ResourceKey.create(Registries.DAMAGE_TYPE,
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"volcanic_gas"));
    /** Ticks between looks at the gas chunk under a player. */
    static final int LOOKUP=4;

    /** The source of the empty-bar beat: our type, or drowning where a datapack removed it. */
    static DamageSource source(ServerPlayer player) {
        return player.level().registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).get(DAMAGE_TYPE)
                .map(DamageSource::new).orElseGet(()->player.damageSources().drown());
    }

    private static final class Standing {
        long column=Long.MIN_VALUE;int checked=Integer.MIN_VALUE;VolcanicGas.GasChunk chunk=VolcanicGas.GasChunk.EMPTY;
        final Breath.Tracker breath=new Breath.Tracker();
    }

    public static void register() {
        Map<UUID,Standing> standing=new HashMap<>();
        var mobs=new VolcanicGasMobs.Sweep();
        ServerTickEvents.END_SERVER_TICK.register(server->{
            int tick=server.getTickCount();
            for(ServerPlayer player:server.getPlayerList().getPlayers()) {
                if(!player.isAlive()||player.isCreative()||player.isSpectator()||player.canBreatheUnderwater()
                        ||player.isEyeInFluid(FluidTags.WATER)||Breath.EFFECTS_PROTECT&&MobEffectUtil.hasWaterBreathing(player)) {
                    standing.remove(player.getUUID());continue;
                }
                var level=player.level();
                if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) {
                    standing.remove(player.getUUID());continue;
                }
                var gas=generator.model().volcanicGas();
                int bx=player.getBlockX(),bz=player.getBlockZ();
                long column=((long)bx<<32)^(bz&0xFFFFFFFFL);
                var was=standing.computeIfAbsent(player.getUUID(),id->new Standing());
                if(was.column!=column||tick-was.checked>=LOOKUP) {
                    was.chunk=gas.chunk(Math.floorDiv(bx,16),Math.floorDiv(bz,16));
                    was.column=column;was.checked=tick;
                }
                // VO-12: the volcano's state scales the gas it owns (restless x1.5, erupting x2, cooling x1.2).
                double c=VolcanoUnrest.scaled(level,was.chunk,VolcanicGas.concentration(was.chunk,bx,player.getEyeY(),bz));
                double loss=Breath.loss(c);
                if(loss<=0) {
                    // Out of the gas, or in a skin too thin to count: vanilla's refill is the player's own again.
                    was.breath.reset();
                    continue;
                }
                var step=was.breath.tick(tick,player.getAirSupply(),loss);
                player.setAirSupply(step.air());
                for(int i=0;i<step.hurts();i++) player.hurtServer((ServerLevel)level,source(player),Breath.DAMAGE);
            }
            // Mobs (VO-7): the same rule on the same set-based accumulator, every few ticks, for the gas chunks near a player.
            if(tick%VolcanicGasMobs.EVERY==0) {
                for(var level:server.getAllLevels()) {
                    var gas=VolcanicGasMobs.gasOf(level);
                    if(gas!=null&&!level.players().isEmpty()) mobs.run(level,gas,tick);
                }
                mobs.end(tick);
            }
            if(standing.size()>server.getPlayerList().getPlayerCount()*2)
                standing.keySet().removeIf(id->server.getPlayerList().getPlayer(id)==null);
        });
    }
}
