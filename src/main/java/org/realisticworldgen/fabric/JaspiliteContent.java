package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
import net.minecraft.world.level.material.MapColor;

public final class JaspiliteContent {
    private JaspiliteContent() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    public static final Block JASPILITE=new Block(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("jaspilite"))).mapColor(MapColor.COLOR_RED)
            .sound(BlockSoundSets.STONE).strength(1.8F,6F).requiresCorrectToolForDrops()
            .instrument(NoteBlockInstrument.BASEDRUM)) {
        @Override protected InteractionResult useItemOn(ItemStack stack,BlockState state,Level level,BlockPos pos,
                                                         Player player,InteractionHand hand,BlockHitResult hit) {
            if(StreakTesting.use(stack,state,pos,player,hand)) return InteractionResult.SUCCESS;
            return super.useItemOn(stack,state,level,pos,player,hand,hit);
        }
    };

    static void register() {
        Registry.register(BuiltInRegistries.BLOCK,id("jaspilite"),JASPILITE);
        var item=new BlockItem(JASPILITE,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id("jaspilite"))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id("jaspilite"),item);item.registerBlocks(Item.BY_BLOCK,item);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->entries.accept(item));
    }
}
