package org.realisticworldgen.fabric.ageing;

import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.fabricmc.fabric.api.registry.OxidizableBlocksRegistry;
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
import net.minecraft.world.level.material.MapColor;

import java.util.ArrayList;
import java.util.List;

/** Metal ladders, permanent stone shapes and one-way laterite. Only the metals register
 *  Fabric transitions. Two entry points run at different times:
 *  {@link #registerContent()} from WorldgenContent.register (the in-memory test bootstrap calls that), and
 *  {@link #registerTransitions()} from the mod initializer only, because Fabric's registration needs its mixin. */
public final class AgeingRegistry {
    private AgeingRegistry() {}
    private static final List<AgeingSet<?>> SETS=new ArrayList<>();
    private static final List<ShapeSet> SHAPES=new ArrayList<>();
    /** The ladders the game registers. */
    public static List<AgeingSet<?>> sets() {return List.copyOf(SETS);}
    /** The slab, stairs and wall sets of blocks that do not age. */
    public static List<ShapeSet> shapeSets() {return List.copyOf(SHAPES);}

    private static final AgeingSet.Sink GAME=new AgeingSet.Sink() {
        @Override public void block(Identifier id,Block block) {Registry.register(BuiltInRegistries.BLOCK,id,block);}
        @Override public void item(Identifier id,Block block) {
            var item=new BlockItem(block,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id)).useBlockDescriptionPrefix());
            Registry.register(BuiltInRegistries.ITEM,id,item);item.registerBlocks(Item.BY_BLOCK,item);
        }
        @Override public void nextStage(Block from,Block to) {OxidizableBlocksRegistry.registerNextStage(from,to);}
        @Override public void waxable(Block unwaxed,Block waxed) {OxidizableBlocksRegistry.registerWaxable(unwaxed,waxed);}
    };

    private static boolean content,transitions;
    /** Called from WorldgenContent.register. */
    public static synchronized void registerContent() {
        if(content) return;
        content=true;
        // Built here, not in a static initialiser: building makes blocks, which needs the block registry open (MATERIAL-USES.md line 326).
        SETS.add(BronzeLadder.build());
        SETS.add(SilverLadder.build());
        SETS.add(LeadLadder.build());
        for(var set:SETS) {
            set.registerContent(GAME);
            CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.BUILDING_BLOCKS).register(e->{for(var en:set.entries()) e.accept(en.block());});
        }
        for (var polish : GarnetPolish.values()) registerShapes(polish.build());
        registerLaterite();
    }

    private static void registerShapes(ShapeSet shapes) {
        var id = AgeingSet.id(shapes.base);
        GAME.block(id, shapes.baseBlock);
        GAME.item(id, shapes.baseBlock);
        shapes.registerContent(GAME);
        SHAPES.add(shapes);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.BUILDING_BLOCKS).register(entries -> {
            entries.accept(shapes.baseBlock);
            entries.accept(shapes.stairs);
            entries.accept(shapes.slab);
            if (shapes.wall != null) entries.accept(shapes.wall);
        });
    }

    // MU-5. Only the cured block has shapes. Neither stage belongs in the metal transition tables.
    private static void registerLaterite() {
        String name = "hardened_laterite_bricks";
        var hard = new Block(BlockBehaviour.Properties.of()
                .setId(ResourceKey.create(Registries.BLOCK, AgeingSet.id(name)))
                .mapColor(MapColor.TERRACOTTA_RED).sound(BlockSoundSets.STONE)
                .strength(2.0F, 6.0F).requiresCorrectToolForDrops());

        var id = AgeingSet.id("soft_laterite_bricks");
        var soft = new SoftLateriteBlock(hard, BlockBehaviour.Properties.of()
                .setId(ResourceKey.create(Registries.BLOCK, id))
                .mapColor(MapColor.TERRACOTTA_ORANGE).sound(BlockSoundSets.GRAVEL).strength(.6F));
        GAME.block(id, soft);
        GAME.item(id, soft);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.BUILDING_BLOCKS).register(entries -> entries.accept(soft));
        registerShapes(ShapeSet.build(name, hard, true));
    }

    /** Called from RealisticWorldgen.onInitialize, never from a test. */
    public static synchronized void registerTransitions() {
        if(transitions) return;
        transitions=true;
        for(var set:SETS) set.registerTransitions(GAME);
    }
}
