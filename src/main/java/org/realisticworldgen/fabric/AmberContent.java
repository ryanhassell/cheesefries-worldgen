package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityType;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BrushableBlock;
import net.minecraft.world.level.block.entity.BlockEntityTypes;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.PushReaction;

/** NO-27. Only a naturally seeded seam yields amber. An empty copy has no archaeology loot. */
final class AmberContent {
    private AmberContent() {}

    private static final Identifier ID=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"amber_seam");
    static final BrushableBlock SEAM=new BrushableBlock(Blocks.BLACKSTONE,
            SoundEvents.BRUSH_GRAVEL,SoundEvents.BRUSH_GRAVEL_COMPLETED,
            BlockBehaviour.Properties.ofFullCopy(Blocks.BLACKSTONE).setId(ResourceKey.create(Registries.BLOCK,ID))
                    .strength(.7F).pushReaction(PushReaction.POPPED).noLootTable());

    static void register() {
        Registry.register(BuiltInRegistries.BLOCK,ID,SEAM);
        var item=new BlockItem(SEAM,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,ID)).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,ID,item);
        item.registerBlocks(Item.BY_BLOCK,item);
        try {((FabricBlockEntityType)BlockEntityTypes.BRUSHABLE_BLOCK).addValidBlock(SEAM);}
        catch(AssertionError|LinkageError offline) { /* Same standalone bootstrap as DiamondGravelBlock. */ }
    }
}
