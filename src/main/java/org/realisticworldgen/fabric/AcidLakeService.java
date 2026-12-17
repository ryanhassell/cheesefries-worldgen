package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;

/** VO-18 (design 2.4). The acid lake of a crater hurts: a player swimming in water whose biome is {@code realistic_worldgen:crater_lake} takes
 *  {@link #DAMAGE} (1 HP) every {@link #PERIOD} ticks (2 s) of the type {@code realistic_worldgen:acid}. No gear protects and no item corrodes (cut for
 *  scope). A tick service in the manner of {@link VolcanicGasService}: no mixin, no block read, no block written. Creative and spectator players are
 *  not hurt. */
public final class AcidLakeService {
    private AcidLakeService() {}
    /** The damage type of an acid lake ("dissolved in a crater lake"). */
    public static final ResourceKey<DamageType> DAMAGE_TYPE=ResourceKey.create(Registries.DAMAGE_TYPE,
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"acid"));
    /** Health lost a beat, and ticks between beats (one health point per two seconds). */
    public static final float DAMAGE=1f;
    public static final int PERIOD=40;

    /** Whether a player is hurt on this tick: in the lake's water, not creative or spectator, on a beat. A pure function so a test can state the rule. */
    public static boolean hurts(boolean inWater,boolean inCraterLake,boolean immune,int tick) {
        return inWater&&inCraterLake&&!immune&&tick%PERIOD==0;
    }
    /** The source of the beat: our type, or generic where a datapack removed it. */
    static DamageSource source(ServerPlayer player) {
        return player.level().registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).get(DAMAGE_TYPE)
                .map(DamageSource::new).orElseGet(()->player.damageSources().generic());
    }

    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(server->{
            int tick=server.getTickCount();
            if(tick%PERIOD!=0) return;
            for(ServerPlayer player:server.getPlayerList().getPlayers()) {
                if(!player.isAlive()||!player.isInWater()) continue;
                var level=(ServerLevel)player.level();
                boolean lake=level.getBiome(player.blockPosition()).is(VolcanoContent.CRATER_LAKE_BIOME);
                if(hurts(true,lake,player.isCreative()||player.isSpectator(),tick)) player.hurtServer(level,source(player),DAMAGE);
            }
        });
    }
}
