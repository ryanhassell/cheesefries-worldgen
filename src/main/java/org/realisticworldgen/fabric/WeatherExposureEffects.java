package org.realisticworldgen.fabric;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/** Server-side player effects for exposed blizzards and damaging hail; sampling and shelter remain caller-owned. */
public final class WeatherExposureEffects {
    /** Weak entity keys and primitive/string clock data: neither side keeps an entity or level alive. */
    private static final Map<LivingEntity,WeatherExposurePolicy.HailCooldown> HAIL=
        Collections.synchronizedMap(new WeakHashMap<>());
    private WeatherExposureEffects() {}

    /**
     * Applies one bounded exposure pass. The caller supplies ticks since its previous pass, normally five. Frost uses
     * the synchronized vanilla counter, which supplies the powder-snow overlay and movement penalty to server players.
     * Hail retains only a weak-key cooldown; shelter, level change, clock rollback, or a gap in eligible calls resets it.
     * A helmet does not reset it: a blocked strike keeps the cadence an unblocked one would have had. {@link #forget(LivingEntity)} is available to eager entity-removal hooks but is not required for safety.
     */
    public static void apply(ServerLevel level,LivingEntity entity,RegionalWeatherService.Sample weather,
                             double exposure,int elapsedTicks) {
        if(entity==null)return;
        if(level==null||weather==null||entity.level()!=level||!entity.isAlive()||elapsedTicks<=0) {forget(entity);return;}
        if(entity instanceof Player player&&(player.isCreative()||player.isSpectator())) {forget(entity);return;}
        var event=weather.event();
        if(event==null) {forget(entity);return;}

        boolean powder=entity.isInPowderSnow,canFreeze=entity.canFreeze();
        int before=entity.getTicksFrozen(),required=entity.getTicksRequiredToFreeze();
        int frozen=WeatherExposurePolicy.frozenTicks(before,required,event,exposure,elapsedTicks,
            canFreeze,powder);
        if(frozen!=before)entity.setTicksFrozen(frozen);
        // LivingEntity's vanilla check occurs after its outside-powder thaw. At an END_LEVEL_TICK adapter it would
        // always see required-2 and never hurt, so repeat only that check here. Real powder snow already ran it. The
        // vanilla freeze DamageSource also makes Player.hurtServer honor the minecraft:freeze_damage game rule.
        if(!powder&&canFreeze&&required>0&&WeatherExposurePolicy.blizzard(event,exposure)&&frozen>=required
                &&WeatherExposurePolicy.crossed(entity.tickCount,elapsedTicks,WeatherExposurePolicy.FREEZE_DAMAGE_INTERVAL))
            entity.hurtServer(level,entity.damageSources().freeze(),1);

        // The cadence ignores the helmet, so a blocked strike is heard on the rhythm an unblocked one would have had.
        // A helmet turns the strike into a tink; without one it is the glass sound and the damage.
        boolean helmet=!entity.getItemBySlot(EquipmentSlot.HEAD).isEmpty();
        int hailInterval=WeatherExposurePolicy.hailInterval(event,exposure,false);
        if(hailHit(level,entity,elapsedTicks,hailInterval)) {
            if(helmet) {
                level.playSound(null,entity.blockPosition(),AtmosphereContent.sound("weather.hail.tink").value(),
                    SoundSource.WEATHER,.35F,1.8F);
            } else {
                level.playSound(null,entity.blockPosition(),AtmosphereContent.sound("weather.hail.hit").value(),
                    SoundSource.WEATHER,.5F,1.7F);
                entity.hurtServer(level,entity.damageSources().source(DamageTypes.FALLING_BLOCK),
                    WeatherExposurePolicy.HAIL_DAMAGE);
            }
        }
    }

    /** Optional eager cleanup; weak keys already prevent an entity lifetime leak. */
    public static void forget(LivingEntity entity){if(entity!=null)HAIL.remove(entity);}

    private static boolean hailHit(ServerLevel level,LivingEntity entity,int elapsedTicks,int interval) {
        String dimension=level.dimension().identifier().toString();
        synchronized(HAIL) {
            var step=WeatherExposurePolicy.hailStep(HAIL.get(entity),dimension,level.getGameTime(),elapsedTicks,interval);
            if(step.cooldown()==null)HAIL.remove(entity);else HAIL.put(entity,step.cooldown());
            return step.hit();
        }
    }
}
