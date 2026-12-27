package org.realisticworldgen.fabric.ageing;

import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import org.realisticworldgen.fabric.AdditionalMinerals;
import org.realisticworldgen.fabric.JaspiliteContent;
import org.realisticworldgen.fabric.SampleKnowledge;

/** MU-20. Only stones with a mineable source and a reviewed tile. The existing garnet is the abrasive. */
public enum GarnetPolish {
    JASPILITE("polished_jaspilite", () -> JaspiliteContent.JASPILITE),
    SCHIST("schist_flagstone", () -> AdditionalMinerals.rock("mica_schist"));

    private final String base;
    private final Supplier<Block> stone;
    private static final List<ResourceKey<Recipe<?>>> RECIPES = Arrays.stream(values())
            .map(f -> ResourceKey.create(Registries.RECIPE, AgeingSet.id("workshop/" + f.base))).toList();

    GarnetPolish(String base, Supplier<Block> stone) {
        this.base = base;
        this.stone = stone;
    }

    ShapeSet build() {
        var id = ResourceKey.create(Registries.BLOCK, AgeingSet.id(base));
        var block = new Block(BlockBehaviour.Properties.ofFullCopy(stone.get()).setId(id));
        return ShapeSet.build(base, block, true);
    }

    /** Also called on join for existing discoveries. Vanilla ignores missing or already known recipes. */
    public static void unlock(ServerPlayer player) {
        if (SampleKnowledge.knows(player, "garnet")) player.awardRecipesByKey(RECIPES);
    }
}
