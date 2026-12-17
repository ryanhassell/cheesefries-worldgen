package org.realisticworldgen.fabric;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import org.realisticworldgen.planet.WeatherWindPolicy;

import java.util.Collections;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;

/** Adapts exceptional wind to owner force packets or server-owned entity movement. */
public final class WeatherWindEffects {
    private static final Set<ServerPlayer> PUBLISHED=Collections.newSetFromMap(new WeakHashMap<>());
    private WeatherWindEffects() {}

    /** Publishes additive owner-side force without replacing the client-steered player's complete velocity. */
    static boolean publishPlayer(ServerLevel level,ServerPlayer player,RegionalWeatherService.Sample sample,
                                 double exposure,long weatherTick,long sequence) {
        Objects.requireNonNull(level,"wind level");Objects.requireNonNull(player,"wind player");
        Objects.requireNonNull(sample,"wind sample");
        if(!Double.isFinite(exposure)||exposure<0||exposure>1||weatherTick<0||sequence<0)
            throw new IllegalArgumentException("invalid player wind publication");
        if(!eligible(level,player)||player.isSleeping()||exposure==0
                ||Math.hypot(sample.windXMps(),sample.windZMps())<=WeatherWindPolicy.START_METRES_PER_SECOND) {
            clearPlayer(player,weatherTick,sequence);return false;
        }
        WeatherWindPackets.send(player,weatherTick,sequence,sample.windXMps(),sample.windZMps(),exposure);
        PUBLISHED.add(player);return true;
    }

    /** Sends one explicit stop on an active-to-inactive transition; the client TTL remains only a loss fallback. */
    static void clearPlayer(ServerPlayer player,long weatherTick,long sequence) {
        Objects.requireNonNull(player,"wind player");
        if(weatherTick<0||sequence<0)throw new IllegalArgumentException("invalid player wind clear");
        if(PUBLISHED.remove(player))WeatherWindPackets.clear(player,weatherTick,sequence);
    }

    /**
     * Applies one bounded horizontal wind update and requests vanilla's tracked velocity packet. Exposure is the
     * caller's fresh 0..1 shelter result; elapsed ticks are normally one. Vehicles, creative/spectator players and elytra
     * flight are left to their existing movement controllers.
     */
    public static boolean apply(ServerLevel level, LivingEntity entity, RegionalWeatherService.Sample sample,
                                double exposure,int elapsedTicks) {
        Objects.requireNonNull(level,"wind level");Objects.requireNonNull(entity,"wind entity");
        Objects.requireNonNull(sample,"wind sample");
        return apply(level,entity,sample.windXMps(),sample.windZMps(),exposure,elapsedTicks);
    }

    /** {@link #apply(ServerLevel,LivingEntity,RegionalWeatherService.Sample,double,int)} for a wind vector (the vortex push, SV-6). */
    public static boolean apply(ServerLevel level, LivingEntity entity, double windXMps,double windZMps,
                                double exposure,int elapsedTicks) {
        Objects.requireNonNull(level,"wind level");Objects.requireNonNull(entity,"wind entity");
        if(!Double.isFinite(windXMps)||!Double.isFinite(windZMps)||!Double.isFinite(exposure)||exposure<0||exposure>1
                ||elapsedTicks<=0)
            throw new IllegalArgumentException("invalid weather wind application");
        // ServerPlayer motion is client-steered. Replacing the full vector at 20 Hz suppresses normal input; its
        // authoritative weather force is published above and applied additively by the owning client.
        if(entity instanceof ServerPlayer||!eligible(level,entity))return false;
        var before=entity.getDeltaMovement();
        var motion=WeatherWindPolicy.step(new WeatherWindPolicy.Input(windXMps,windZMps,exposure,
                elapsedTicks,!entity.onGround()&&!entity.isInWater(),entity.isCrouching(),
                Math.clamp(entity.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE),0,1),before.x,before.z));
        if(!motion.changed())return false;
        entity.setDeltaMovement(motion.velocityX(),before.y,motion.velocityZ());
        // ServerEntity consumes this flag and publishes the server-owned entity's changed velocity to its trackers.
        entity.syncVelocity=true;
        return true;
    }

    private static boolean eligible(ServerLevel level,LivingEntity entity) {
        return entity.level()==level&&entity.isAlive()&&!entity.isRemoved()&&!entity.noPhysics&&!entity.isSpectator()
                &&!entity.isPassenger()&&!entity.isVehicle()&&!entity.isFallFlying()
                &&!(entity instanceof Player player&&(player.isCreative()||player.isSpectator()));
    }
}
