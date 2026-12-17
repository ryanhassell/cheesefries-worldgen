package org.realisticworldgen.fabric;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import org.realisticworldgen.fabric.fauna.FaunaTags;
import org.realisticworldgen.planet.SodaLakes;
import java.util.ArrayList;
import java.util.List;

/** R230. Soda lake water is harmful, the way it really is. Soda lakes are strongly alkaline: Mono Lake sits near pH 10
 *  and stings the eyes, and Lake Natron reaches pH 12, caustic enough to burn skin. So the harm follows the lake's
 *  chemistry through the same split that colours its water, {@link SodaLakes#hot}:
 *
 *  <ul>
 *  <li>any soda lake, head under water: Nausea, {@link #NAUSEA} ticks. Stinging eyes and a swallowed mouthful. The
 *      effect blends in over seven and a half seconds and starts to fade three seconds before it ends, so a quick dip
 *      barely blurs the view, a long dive builds to the full sway, and while the head stays under (refreshed to five
 *      seconds, never below three and three quarters) it never fades; surfacing clears it in about three.</li>
 *  <li>any soda lake, in the water at all: Hunger I, {@link #HUNGER} ticks. Salt water dehydrates. Hunger I costs .1
 *      exhaustion a second, a food point every forty seconds of wading: several times what moving through water
 *      costs by itself and under a fifth of what sprinting does, a little faster rather than a starvation. Gone three
 *      seconds after leaving.</li>
 *  <li>a hot soda lake, in the water at all: Poison I, {@link #POISON} ticks, as well. The water itself burns. Poison I
 *      does a point of damage every 25 ticks and never takes the last one, so the lake hurts badly and wears a body down
 *      to half a heart over about twenty-four seconds, but kills only by drowning. The check runs every {@link #PERIOD} ticks,
 *      poison's own interval, so refreshing it never speeds the damage, and leaving the water costs at most two more
 *      points over three seconds.</li>
 *  </ul>
 *
 *  Amplifier 0 throughout: a stronger poison ticks faster than the chemistry warrants and a stronger hunger outpaces
 *  eating. No particles, because a swirl of potion motes over a lake reads as magic rather than water; the icons tell a
 *  player what the lake is doing to them. Players and mobs alike, except the types in {@code #realistic_worldgen:soda_hardy} (SF2-2: flamingo, brine shrimp swarm); undead are immune to poison by the game's own rule.
 *
 *  Cheap and confined. Called from every living entity's base tick on the server ({@code PlanetSodaWaterMixin}), it
 *  costs a modulo and a field read for every entity not due its check or not in water, and a due entity is checked at
 *  most once in {@link #PERIOD} ticks, staggered by its id. Only then the zoomed biome at its feet, which is the game's
 *  own cached lookup and rules out every body of water on the planet but a soda lake's; and only inside a soda lake biome
 *  one cached model column, because that biome can reach a few blocks past the lake's quarts and a claimed quart can
 *  hold other water ({@link SodaLakes#bathing}). So nothing happens on the shore band or a cone (the model says dry
 *  ground), in rain (the biome has none, and only standing water counts), in a river mouth or a neighbouring lake, or in
 *  a bucket of the lake's water poured anywhere, including on its own surface. A body in a boat is not in the water. */
public final class SodaLakeWater {
    private SodaLakeWater() {}
    /** Ticks between an entity's checks: poison's damage interval, and never more often than once a second. */
    public static final int PERIOD=25;
    /** Effect durations in ticks, each refreshed at every check while it holds. */
    static final int NAUSEA=100,HUNGER=60,POISON=60;

    /** The whole check, from a living entity's base tick. */
    public static void tick(LivingEntity entity) {
        if((entity.tickCount+entity.getId())%PERIOD!=0||!entity.isInWater()) return;
        if(!(entity.level() instanceof ServerLevel level)||!entity.isAlive()||entity.isSpectator()) return;
        // SF2-2: a type in #realistic_worldgen:soda_hardy (the flamingo, the brine shrimp swarm) lives in this water. One tag
        // read, ahead of the biome lookup.
        if(FaunaTags.sodaHardy(entity)) return;
        if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) return;
        var pos=entity.blockPosition();
        if(!WorldgenContent.sodaLakeBiome(level.getBiome(pos))) return;
        var model=generator.model();var soda=SodaLakes.of(model);
        int lake=soda.bathing(model.column(pos.getX(),pos.getZ()),pos.getX(),pos.getZ(),entity.getY());
        if(lake<0) return;
        for(var effect:effects(soda.hot(lake),entity.isUnderWater())) entity.addEffect(effect);
    }
    /** What a body of this entity type receives (SF2-2): nothing at all when the type is in {@code #realistic_worldgen:soda_hardy}, else
     *  {@link #effects(boolean,boolean)}. Pure on the type id, so a test can drive 600 ticks of checks. */
    public static List<MobEffectInstance> effectsFor(String typeId,boolean hot,boolean under) {
        return FaunaTags.sodaHardy(typeId)?List.of():effects(hot,under);
    }
    /** What a body in soda lake water receives: {@code hot} is {@link SodaLakes#hot} of its lake, {@code under} whether its
     *  head is under the water. */
    public static List<MobEffectInstance> effects(boolean hot,boolean under) {
        var effects=new ArrayList<MobEffectInstance>(3);
        effects.add(new MobEffectInstance(MobEffects.HUNGER,HUNGER,0,false,false,true));
        if(under) effects.add(new MobEffectInstance(MobEffects.NAUSEA,NAUSEA,0,false,false,true));
        if(hot) effects.add(new MobEffectInstance(MobEffects.POISON,POISON,0,false,false,true));
        return effects;
    }
}
