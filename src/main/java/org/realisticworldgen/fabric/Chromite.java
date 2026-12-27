package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import org.realisticworldgen.planet.BlastByproducts;

/** A1. Keep the iron host pair and all its saved map/loot semantics. Only this
 * natural, non-placeable face supplies raw chromite. It has no iron ore tag. */
public final class Chromite {
    private Chromite() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}
    private static final Identifier ID=id("massive_chromite");
    static Block ORE;
    private static Block ore() {
        return new Block(BlockBehaviour.Properties.of()
                .setId(ResourceKey.create(Registries.BLOCK,ID)).mapColor(MapColor.TERRACOTTA_GREEN)
                .strength(3,3).requiresCorrectToolForDrops()) {
            @Override protected ItemStack getCloneItemStack(LevelReader level,BlockPos pos,BlockState state,boolean data) {
                return new ItemStack(NewOreItems.RAW_CHROMITE);
            }
        };
    }

    static void register() {
        ORE=Registry.register(BuiltInRegistries.BLOCK,ID,ore());
        Registry.register(BuiltInRegistries.RECIPE_SERIALIZER,id("stainless"),StainlessRecipe.SERIALIZER);
    }

    /** One byproduct decision per completed blast. The extra row belongs to
     * Worldgen so older Core builds need no knowledge of a new material. */
    public static BlastByproducts.Outcome blast(ItemStack input,ItemStack result,boolean flux,
            String slotId,int count,int limit,RandomSource random) {
        if(!input.is(NewOreItems.RAW_CHROMITE))
            return BlastByproducts.roll(BuiltInRegistries.ITEM.getKey(input.getItem()).toString(),
                    BuiltInRegistries.ITEM.getKey(result.getItem()).toString(),flux,slotId,count,limit,random);
        if(!flux||!result.is(Items.IRON_NUGGET)) return BlastByproducts.NOTHING;
        return recover(slotId,count,limit,random);
    }

    static BlastByproducts.Outcome recover(String slotId,int count,int limit,RandomSource random) {
        String nugget=RealisticWorldgen.ID+":chromium_nugget";
        return new BlastByproducts.Outcome(BlastByproducts.roomFor(nugget,slotId,count,limit)?nugget:null,
                random.nextDouble()<BlastByproducts.FLUX_SPENT);
    }
}
