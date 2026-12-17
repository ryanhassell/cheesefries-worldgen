package org.realisticworldgen.fabric.ageing;

import java.util.Locale;
import java.util.Objects;

/** THE AGEING RULE RECORD (MU-1): everything a ladder decides, in one place. The stage enum is the ladder's own class, so
 *  vanilla's "same ageing type" test ({@code getAge().getClass()}) never mixes it with copper or another metal.
 *
 *  @param name      the metal in ids, for example {@code bronze}
 *  @param stageClass its own enum, never {@code WeatheringCopper.WeatherState}; the constants run from fresh to oldest
 *  @param rule      vanilla's neighbour rule or the flat rule
 *  @param flatChance the chance after the gate for {@link AgeRule#FLAT}; proposed .5, about 40 minutes a stage
 *  @param trigger   the condition for leaving a stage
 *  @param saltable  whether salt (MU-4) may move a block of this metal one age on */
public record AgeingMetal<T extends Enum<T>>(String name,Class<T> stageClass,AgeRule rule,float flatChance,AgeTrigger trigger,boolean saltable) {
    public AgeingMetal {
        Objects.requireNonNull(name);Objects.requireNonNull(stageClass);Objects.requireNonNull(rule);Objects.requireNonNull(trigger);
        if(stageClass.getEnumConstants().length<2) throw new IllegalArgumentException(name+": a ladder needs at least two stages");
        if(stageClass.getName().equals("net.minecraft.world.level.block.WeatheringCopper$WeatherState"))
            throw new IllegalArgumentException(name+": a metal must have its own stage enum, copper's would freeze copper");
        if(rule==AgeRule.FLAT&&!(flatChance>0f&&flatChance<=1f)) throw new IllegalArgumentException(name+": flat chance must be in (0,1]");
    }
    public T[] stages() {return stageClass.getEnumConstants();}
    public int stageCount() {return stages().length;}

    /** {@code [waxed_][stage_]metal_shape}. The fresh stage has no word, as vanilla's copper block has none. */
    public String blockName(int stage,AgeShape shape,boolean waxed) {
        return (waxed?"waxed_":"")+(stage==0?"":stages()[stage].name().toLowerCase(Locale.ROOT)+"_")+name+"_"+shape.suffix;
    }
}
