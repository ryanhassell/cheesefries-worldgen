package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.fabricmc.fabric.api.particle.v1.FabricParticleTypes;
import net.minecraft.core.Registry;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.storage.loot.LootTable;

/** GOLD-PANNING 2.4: the pan, the gold flake and the pinch of black sand. The four pan loot tables, the three recipes and the
 *  {@code pannable} block tag are data. Registered after {@link GildedContent} (black sand is a recipe result, the gilded blocks are
 *  what a pan also takes).
 *
 *  <p>{@code gold_pan} is a {@link GoldPanItem} (PAN-3); the two other items are plain ingredients. */
public final class GoldPanContent {
    private GoldPanContent() {}

    /** The pan's durability: 250 pans. */
    public static final int PAN_DURABILITY=250;

    public static final Item GOLD_PAN=new GoldPanItem(new Item.Properties().setId(itemKey("gold_pan")).durability(PAN_DURABILITY));
    public static final Item HAND_LENS=new HandLensItem(new Item.Properties().setId(itemKey("hand_lens")).stacksTo(1));
    public static final SimpleParticleType GARNET_WASH=FabricParticleTypes.simple();
    /** Nine flakes make a gold nugget. */
    public static final Item GOLD_FLAKE=new Item(new Item.Properties().setId(itemKey("gold_flake")));
    /** Four pinches make a black sand block. */
    public static final Item BLACK_SAND_PINCH=new Item(new Item.Properties().setId(itemKey("black_sand_pinch")));

    /** The four pan tables, by the tier of the generator's own rule they answer to (2.4). */
    public static final ResourceKey<LootTable> PAN_LEAN=table("pan/pan_lean"),PAN_PAYSTREAK=table("pan/pan_paystreak"),
            PAN_POCKET=table("pan/pan_pocket"),PAN_BLACK_SAND=table("pan/pan_black_sand");

    /** The block tag of the plain bed blocks a pan works (2.1); the gilded blocks are {@code #realistic_worldgen:gilded}. */
    public static final String PANNABLE_TAG="pannable";
    public static final TagKey<Block> PANNABLE=TagKey.create(Registries.BLOCK,id(PANNABLE_TAG));

    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}
    private static ResourceKey<Item> itemKey(String path) {return ResourceKey.create(Registries.ITEM,id(path));}
    private static ResourceKey<LootTable> table(String path) {return ResourceKey.create(Registries.LOOT_TABLE,id(path));}

    /** The pan table of a tier. */
    public static ResourceKey<LootTable> panTable(org.realisticworldgen.planet.PlacerTier tier) {
        return switch(tier) {
            case LEAN -> PAN_LEAN;
            case PAYSTREAK -> PAN_PAYSTREAK;
            case POCKET -> PAN_POCKET;
            case BLACK_SAND -> PAN_BLACK_SAND;
        };
    }

    public static void register() {
        GoldPanStockService.register();
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("garnet_wash"),GARNET_WASH);
        Registry.register(BuiltInRegistries.ITEM,id("gold_pan"),GOLD_PAN);
        Registry.register(BuiltInRegistries.ITEM,id("gold_flake"),GOLD_FLAKE);
        Registry.register(BuiltInRegistries.ITEM,id("black_sand_pinch"),BLACK_SAND_PINCH);
        Registry.register(BuiltInRegistries.ITEM,id("hand_lens"),HAND_LENS);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.TOOLS_AND_UTILITIES).register(entries->{
            entries.accept(GOLD_PAN);entries.accept(HAND_LENS);
        });
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.INGREDIENTS).register(entries->{
            entries.accept(GOLD_FLAKE);entries.accept(BLACK_SAND_PINCH);
        });
    }
}
