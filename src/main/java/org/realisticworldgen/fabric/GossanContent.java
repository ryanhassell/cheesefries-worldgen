package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.BlockHitResult;

/** The copper stains use the two approved C tiles. Rust stays ordinary volcanic oxide rock. */
final class GossanContent {
    private GossanContent() {}

    static final Block GREEN=stone("gossan_green",MapColor.COLOR_GREEN);
    static final Block BLUE=stone("gossan_blue",MapColor.COLOR_BLUE);

    private static Identifier id(String name) {
        return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,name);
    }

    private static Block stone(String name,MapColor colour) {
        return new Block(BlockBehaviour.Properties.ofFullCopy(VolcanoContent.OXIDE_ROCK)
                .setId(ResourceKey.create(Registries.BLOCK,id(name))).mapColor(colour)) {
            @Override protected InteractionResult useItemOn(ItemStack stack,BlockState state,Level level,BlockPos pos,
                                                             Player player,InteractionHand hand,BlockHitResult hit) {
                if(CopperSeeps.brush(stack,state,pos,player,hand)) return InteractionResult.SUCCESS;
                return super.useItemOn(stack,state,level,pos,player,hand,hit);
            }
        };
    }

    static void register() {
        register("gossan_green",GREEN);
        register("gossan_blue",BLUE);
    }

    private static void register(String name,Block block) {
        Registry.register(BuiltInRegistries.BLOCK,id(name),block);
        var item=new BlockItem(block,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id(name)))
                .useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id(name),item);
        item.registerBlocks(Item.BY_BLOCK,item);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->entries.accept(item));
    }

    static String hint(Block block) {
        if(block!=GREEN&&block!=BLUE&&block!=VolcanoContent.OXIDE_ROCK) return null;
        return "tooltip."+RealisticWorldgen.ID+".prospect."+BuiltInRegistries.BLOCK.getKey(block).getPath();
    }
}
