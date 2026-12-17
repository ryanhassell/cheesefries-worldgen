package org.realisticworldgen.fabric.season;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.animal.rabbit.Rabbit;
import org.realisticworldgen.fabric.mob.MobSpawns;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.season.RabbitCoatRule;

import java.util.function.Consumer;

/** SN-16c: the server side of the rabbit's winter coat (SEASONS 4.9 E11). The rule is {@link RabbitCoatRule}; this reads the
 *  year where the rabbit stands from {@link FaunaClimate} and the cell's coldest daily mean, and sets the vanilla variant. */
public final class RabbitCoats {
    /** The NBT tag that keeps the coat a rabbit had before this mod whitened it. */
    public static final String COAT_TAG = "realistic_worldgen:coat";

    private RabbitCoats() {}

    /** The vanilla variant a serialized name stands for, or null. */
    public static Rabbit.Variant variantOf(String serializedName) {
        for (Rabbit.Variant v : Rabbit.Variant.values()) {
            if (v.getSerializedName().equals(serializedName)) return v;
        }
        return null;
    }

    /**
     * One check of one rabbit. Returns the new tag value (empty for none); sets the variant through {@code setter} when it
     * changes. A level without a planet, or with the seasons rule off, leaves every rabbit alone.
     */
    public static String check(ServerLevel level, BlockPos pos, Rabbit.Variant variant, String original, long identityBits,
                               Consumer<Rabbit.Variant> setter) {
        String tag = original == null ? "" : original;
        if (!Seasons.serviceEnabled() || !SeasonRules.effectsEnabled(level.getServer())) return tag;
        PlanetModel model = MobSpawns.planet(level);
        if (model == null) return tag;
        var air = FaunaClimate.at(level, pos);
        double coldest = FaunaClimate.coldestDailyMean(level, model, pos);
        boolean white = RabbitCoatRule.wantsWhite(air.localPhase(), coldest, RabbitCoatRule.offsetOf(identityBits));
        switch (RabbitCoatRule.decide(variant.getSerializedName(), tag, white)) {
            case TURN_WHITE -> {
                setter.accept(Rabbit.Variant.WHITE);
                return variant.getSerializedName();
            }
            case RESTORE -> {
                Rabbit.Variant back = variantOf(RabbitCoatRule.restoredCoat(tag));
                setter.accept(back == null ? Rabbit.Variant.BROWN : back);
                return "";
            }
            case FORGET -> {return "";}
            default -> {return tag;}
        }
    }
}
