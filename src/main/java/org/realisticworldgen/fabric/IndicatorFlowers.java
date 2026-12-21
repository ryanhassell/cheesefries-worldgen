package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.component.SuspiciousStewEffects;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.FlowerBlock;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;

import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.Map;

/** A specimen can be picked and grown in a garden. Only wild patches are evidence. */
final class IndicatorFlowers {
    private IndicatorFlowers() {}
    private static final Map<SurfaceProspecting.Flower,Block> PLANTS=new EnumMap<>(SurfaceProspecting.Flower.class);
    private static final Map<Block,SurfaceProspecting.Flower> SPECIES=new IdentityHashMap<>();

    static void register() {
        for(var species:SurfaceProspecting.Flower.values()) {
            var id=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,species.path);
            var block=new FlowerBlock(SuspiciousStewEffects.EMPTY,BlockBehaviour.Properties.of()
                    .setId(ResourceKey.create(Registries.BLOCK,id)).mapColor(MapColor.PLANT)
                    .instabreak().noCollision().noOcclusion().sound(BlockSoundSets.GRASS)
                    .offsetType(BlockBehaviour.OffsetType.XZ).pushReaction(PushReaction.POPPED).ignitedByLava());
            Registry.register(BuiltInRegistries.BLOCK,id,block);
            var item=new BlockItem(block,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id))
                    .useBlockDescriptionPrefix());
            Registry.register(BuiltInRegistries.ITEM,id,item);
            item.registerBlocks(Item.BY_BLOCK,item);
            PLANTS.put(species,block);
            SPECIES.put(block,species);
            CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->entries.accept(item));
        }
    }

    static Block block(SurfaceProspecting.Flower species) {return PLANTS.get(species);}
    static SurfaceProspecting.Flower species(Block block) {return SPECIES.get(block);}
    static String hint(Block block) {
        var flower=species(block);
        return flower==null?null:"tooltip."+RealisticWorldgen.ID+".prospect."+flower.path;
    }
}
