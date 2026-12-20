package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.valueproviders.UniformInt;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DropExperienceBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;

/** CP-8 (CHROMITE-PERIDOT 4.2, P2). Peridot, mined from the rock: a STANDALONE block, shown as "Olivine", that drops one Peridot (Fortune
 *  and silk touch as a diamond ore's do), the way Red Corundum drops Ruby.
 *
 *  <p>It is deliberately not a {@code HostOreTable} pair: a table row needs a {@link org.realisticworldgen.planet.Deposits.Ore}, and with no
 *  deposit type a body would be demanded by the census. Only {@link VolcanicOres} lays it, as one in {@link VolcanicOres#PERIDOT_ONE_IN} of
 *  the peridotite nodules of a young basalt flow (San Carlos peridot comes out of basalt in just this way). Properties are
 *  diamond ore's with peridotite's sound and map colour, as {@link HostOreContent} does for its gems; experience 3 to 7 as a diamond ore.
 *  The tooltip line under its name ({@code Peridotite Peridot Ore}) is {@link OreTooltips}' route, which asks {@link #isOre}. */
public final class PeridotContent {
    private PeridotContent() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    public static final String ORE_ID="peridotite_peridot_ore";

    public static final Block PERIDOT_ORE=create();

    private static Block create() {
        var host=OphioliteContent.PERIDOTITE.defaultBlockState();
        var props=BlockBehaviour.Properties.ofFullCopy(BuiltInRegistries.BLOCK.getValue(Identifier.parse("minecraft:diamond_ore")))
                .setId(ResourceKey.create(Registries.BLOCK,id(ORE_ID)))
                .sound(host.getSounds().orElseThrow()).mapColor(host.getMapColor(EmptyBlockGetter.INSTANCE,BlockPos.ZERO));
        return new DropExperienceBlock(UniformInt.of(3,7),props);
    }

    /** Whether this block is the peridot ore. */
    public static boolean isOre(Block block) {return block==PERIDOT_ORE;}

    private static boolean registered;
    /** Called from WorldgenContent.register next to the other ore blocks, so the in-memory tests register the same way the game does. */
    static synchronized void register() {
        if(registered) return;
        registered=true;
        var key=id(ORE_ID);
        Registry.register(BuiltInRegistries.BLOCK,key,PERIDOT_ORE);
        var item=new BlockItem(PERIDOT_ORE,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,key)).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,key,item);item.registerBlocks(Item.BY_BLOCK,item);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->entries.accept(item));
    }
}
