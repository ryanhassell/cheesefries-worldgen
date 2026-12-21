package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemInstance;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.planet.PlacerGold;
import org.realisticworldgen.planet.PlacerTier;

import java.util.List;

/** The placer loot tables by key (RIVER-GOLD 3.5) and the brush's own roll, public so that the gold pan reuses both. */
public final class PlacerLoot {
    private PlacerLoot() {}

    public static final ResourceKey<LootTable> LEAN=key("archaeology/placer_gold_lean"),
            PAYSTREAK=key("archaeology/placer_gold"),
            POCKET=key("archaeology/placer_gold_pocket"),
            BLACK_SAND=key("archaeology/placer_gold_black_sand"),
            DIAMOND=key("archaeology/placer_diamond");

    private static ResourceKey<LootTable> key(String path) {
        return ResourceKey.create(Registries.LOOT_TABLE,Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path));
    }

    /** The table a tier uses. */
    public static ResourceKey<LootTable> of(PlacerTier tier) {
        return switch(tier) {
            case LEAN -> LEAN;
            case PAYSTREAK -> PAYSTREAK;
            case POCKET -> POCKET;
            case BLACK_SAND -> BLACK_SAND;
        };
    }

    private static final ResourceKey<LootTable> SILVER_LEAN=key("archaeology/placer_gold_lean_silver"),
            SILVER_PAYSTREAK=key("archaeology/placer_gold_silver"),
            SILVER_POCKET=key("archaeology/placer_gold_pocket_silver"),
            SILVER_BLACK_SAND=key("archaeology/placer_gold_black_sand_silver");

    /** Only a naturally generated gilded block gets this draw. The silver-bearing
     *  tables move eight of the hundred outcomes from flint to one silver nugget.
     *  Keep a single pool so the brush and the pan both recover the same stack.
     *  Save the chosen key and the original loot seed on the brushable itself. */
    static ResourceKey<LootTable> natural(PlacerTier tier,double silver,long seed,int x,int y,int z) {
        if(!(silver>0&&PlacerGold.u(seed,0x51A9E2L,x,y,z)<silver)) return of(tier);
        return switch(tier) {
            case LEAN -> SILVER_LEAN;
            case PAYSTREAK -> SILVER_PAYSTREAK;
            case POCKET -> SILVER_POCKET;
            case BLACK_SAND -> SILVER_BLACK_SAND;
        };
    }

    /** The brush's own roll ({@code BrushableBlockEntity.unpackLootTable}): the same table lookup and the same ORIGIN (the block's
     *  centre), luck, THIS_ENTITY, TOOL and ARCHAEOLOGY parameters. The brush keeps the first stack, so a caller does too. */
    public static List<ItemStack> roll(ServerLevel level,BlockPos origin,LivingEntity who,ItemInstance tool,PlacerTier tier,long seed) {
        return roll(level,origin,who,tool,of(tier),seed);
    }

    /** The same roll for any archaeology table by key (the pan rolls a gilded block's own table and seed, and its four pan tables). */
    public static List<ItemStack> roll(ServerLevel level,BlockPos origin,LivingEntity who,ItemInstance tool,ResourceKey<LootTable> key,long seed) {
        var table=level.getServer().reloadableRegistries().getLootTable(key);
        var params=new LootParams.Builder(level)
                .withParameter(LootContextParams.ORIGIN,Vec3.atCenterOf(origin))
                .withLuck(who.getLuck())
                .withParameter(LootContextParams.THIS_ENTITY,who)
                .withParameter(LootContextParams.TOOL,tool)
                .create(LootContextParamSets.ARCHAEOLOGY);
        return table.getRandomItems(params,seed);
    }
}
