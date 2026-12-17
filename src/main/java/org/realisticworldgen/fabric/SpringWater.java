package org.realisticworldgen.fabric;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import org.realisticworldgen.planet.HotSprings;

/** R231. Bathing in a hot spring heals: the healing counterpart of R230's soda lake water, which harms, and written to the
 *  same shape so the two can be read against each other.
 *
 *  A body standing or swimming in a hot spring's water gets Regeneration I, {@link #REGENERATION} ticks, refreshed while it
 *  stays in. Amplifier 0 throughout, as the soda lake's effects are: Regeneration II heals twice as fast, which is a potion's
 *  business and not a warm pool's. No particles, because a swirl of potion motes over a pool reads as magic rather than as
 *  hot water; the icon tells a player what the water is doing for them. Players and mobs alike.
 *
 *  <h2>No stacking abuse</h2>
 *  The trap is that refreshing an effect makes it heal FASTER. Regeneration's own tick fires when the duration remaining is a
 *  multiple of its interval (50 ticks at amplifier 0, {@code 50 >> amplifier}), so an effect refreshed to a full duration
 *  every second would pass a multiple of 50 every second and heal a heart every two seconds instead of every five. R230 met
 *  the same thing with poison and answered it the same way: the check runs on the EFFECT'S OWN INTERVAL, {@link #PERIOD}
 *  ticks, and refreshes to exactly twice it. Each check restores the duration to 100 with the entity mid-way through its
 *  interval, so between two checks the duration passes a multiple of 50 exactly once, and the heal comes at the rate the game
 *  gives it and no faster — however long a player sits in the pool.
 *
 *  It is also the R231 check: at most once a second (this is once in two and a half), and on entities actually in water.
 *  Leaving costs at most two more heals over five seconds, as leaving a soda lake costs two more poison ticks over three.
 *
 *  <h2>Cheap and confined</h2>
 *  Called from every living entity's base tick on the server ({@code PlanetSpringWaterMixin}), it costs a modulo and a field
 *  read for every entity not due its check or not in water, and a due entity is checked at most once in {@link #PERIOD}
 *  ticks, staggered by its id. Only then the zoomed biome at its feet, which is the game's own cached lookup and rules out
 *  every body of water on the planet but a spring's; and only inside the hot springs biome the model's own rule
 *  ({@link HotSprings#bathing}), because that biome reaches a few blocks past the quarts it claims and a claimed quart holds
 *  plenty of ground that is not a pool. So nothing happens on the warm ground round the pools, in rain, in a lake or river
 *  beside a cluster, or in a bucket of a spring's water poured anywhere else. A body in a boat is not in the water. */
public final class SpringWater {
    private SpringWater() {}
    /** Ticks between an entity's checks: Regeneration I's own interval, {@code 50 >> amplifier}, and so never more often
     *  than once a second. */
    static final int PERIOD=50;
    /** The duration refreshed at every check while the body stays in: exactly twice the interval, so the effect never lapses
     *  between checks and never ticks twice for one. */
    static final int REGENERATION=100;

    /** The whole check, from a living entity's base tick. */
    public static void tick(LivingEntity entity) {
        if((entity.tickCount+entity.getId())%PERIOD!=0||!entity.isInWater()) return;
        if(!(entity.level() instanceof ServerLevel level)||!entity.isAlive()||entity.isSpectator()) return;
        if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) return;
        var pos=entity.blockPosition();
        if(!level.getBiome(pos).is(WorldgenContent.HOT_SPRINGS_BIOME)) return;
        if(!HotSprings.of(generator.model()).bathing(pos.getX(),pos.getZ(),entity.getY())) return;
        entity.addEffect(effect());
    }
    /** What a body in a hot spring's water receives. */
    static MobEffectInstance effect() {
        return new MobEffectInstance(MobEffects.REGENERATION,REGENERATION,0,false,false,true);
    }
}
