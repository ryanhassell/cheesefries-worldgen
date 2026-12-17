package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ToolMaterial;
import net.minecraft.world.item.equipment.ArmorMaterial;
import net.minecraft.world.item.equipment.ArmorType;
import net.minecraft.world.item.equipment.EquipmentAsset;
import net.minecraft.world.item.equipment.EquipmentAssets;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** NO-10b (NEW-ORES 5.1). Bronze: tools and armour between 26.3's copper tier and iron, and the bronze lantern. Brass is only an
 *  ingot (NewOreItems) and a recipe; the bell is vanilla's own, given a recipe in data. Bronze takes 3 copper + 1 tin for 4 ingots.
 *
 *  <p>The numbers (the proposal of 5.1, each between COPPER's and IRON's, asserted by BronzeContentTests):
 *  <pre>
 *            durability  speed  damage  enchant   mines (incorrect_for tag)
 *   COPPER      190       5.0    1       13       copper's: no iron ore, no diamond ore
 *   BRONZE      220       5.5    1.5     14       copper's, same two entries
 *   IRON        250       6.0    2       14       iron's: no diamond ore
 *   armour      COPPER 11 x (1,3,4,2)    BRONZE 13 x (2,4,5,2)    IRON 15 x (2,5,6,2)     enchant 8, 9, 9; toughness 0
 *  </pre>
 *  The tools are plain items made by {@code Item.Properties.sword/pickaxe/axe/shovel/hoe}, the armour by {@code humanoidArmor}, with
 *  the attack numbers of the copper items. The worn layers are the bronze equipment asset
 *  (assets/realistic_worldgen/equipment/bronze.json). Trims on bronze are NO-21b's. */
public final class BronzeContent {
    private BronzeContent() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    /** Blocks a bronze tool cannot mine for drops: copper's, the diamond and the iron tier. */
    public static final TagKey<Block> INCORRECT_FOR_BRONZE_TOOL=TagKey.create(Registries.BLOCK,id("incorrect_for_bronze_tool"));
    public static final TagKey<Item> BRONZE_TOOL_MATERIALS=TagKey.create(Registries.ITEM,id("bronze_tool_materials")),
            REPAIRS_BRONZE_ARMOR=TagKey.create(Registries.ITEM,id("repairs_bronze_armor"));
    public static final ResourceKey<EquipmentAsset> ASSET=ResourceKey.create(EquipmentAssets.ROOT_ID,id("bronze"));

    public static final ToolMaterial TOOL=new ToolMaterial(INCORRECT_FOR_BRONZE_TOOL,220,5.5F,1.5F,14,BRONZE_TOOL_MATERIALS);
    public static final ArmorMaterial ARMOR=new ArmorMaterial(13,defense(2,4,5,2,5),9,SoundEvents.ARMOR_EQUIP_IRON,0F,0F,REPAIRS_BRONZE_ARMOR,ASSET);

    private static Map<ArmorType,Integer> defense(int boots,int leggings,int chest,int helmet,int body) {
        var m=new EnumMap<ArmorType,Integer>(ArmorType.class);
        m.put(ArmorType.BOOTS,boots);m.put(ArmorType.LEGGINGS,leggings);m.put(ArmorType.CHESTPLATE,chest);m.put(ArmorType.HELMET,helmet);m.put(ArmorType.BODY,body);
        return m;
    }

    private static final Map<String,Item> TOOLS=new LinkedHashMap<>(),ARMOUR=new LinkedHashMap<>();
    private static Item make(Map<String,Item> into,String path,Item.Properties p) {
        var item=new Item(p.setId(ResourceKey.create(Registries.ITEM,id(path))));
        into.put(path,item);
        return item;
    }
    public static final Item SWORD=make(TOOLS,"bronze_sword",new Item.Properties().sword(TOOL,3F,-2.4F)),
            SHOVEL=make(TOOLS,"bronze_shovel",new Item.Properties().shovel(TOOL,1.5F,-3F)),
            PICKAXE=make(TOOLS,"bronze_pickaxe",new Item.Properties().pickaxe(TOOL,1F,-2.8F)),
            AXE=make(TOOLS,"bronze_axe",new Item.Properties().axe(TOOL,7F,-3.2F)),
            HOE=make(TOOLS,"bronze_hoe",new Item.Properties().hoe(TOOL,-1F,-2F));
    public static final Item HELMET=make(ARMOUR,"bronze_helmet",new Item.Properties().humanoidArmor(ARMOR,ArmorType.HELMET)),
            CHESTPLATE=make(ARMOUR,"bronze_chestplate",new Item.Properties().humanoidArmor(ARMOR,ArmorType.CHESTPLATE)),
            LEGGINGS=make(ARMOUR,"bronze_leggings",new Item.Properties().humanoidArmor(ARMOR,ArmorType.LEGGINGS)),
            BOOTS=make(ARMOUR,"bronze_boots",new Item.Properties().humanoidArmor(ARMOR,ArmorType.BOOTS));

    public static final Identifier LANTERN_ID=id("bronze_lantern");
    /** Vanilla's lantern in every property (light 15, hanging, sound, strength, push reaction); only the id and the tile are ours. */
    public static final LanternBlock LANTERN=new LanternBlock(BlockBehaviour.Properties.ofFullCopy(Blocks.LANTERN)
            .setId(ResourceKey.create(Registries.BLOCK,LANTERN_ID)));
    public static final BlockItem LANTERN_ITEM=new BlockItem(LANTERN,
            new Item.Properties().setId(ResourceKey.create(Registries.ITEM,LANTERN_ID)).useBlockDescriptionPrefix());

    /** The nine tool and armour items by path, in registration order. */
    public static Map<String,Item> items() {
        var all=new LinkedHashMap<String,Item>(TOOLS);
        all.putAll(ARMOUR);
        return java.util.Collections.unmodifiableMap(all);
    }

    private static boolean registered;
    /** Called from WorldgenContent.register next to NewOreItems, so the in-memory tests register the same way the game does. */
    static synchronized void register() {
        if(registered) return;
        registered=true;
        for(var e:items().entrySet()) Registry.register(BuiltInRegistries.ITEM,id(e.getKey()),e.getValue());
        Registry.register(BuiltInRegistries.BLOCK,LANTERN_ID,LANTERN);
        Registry.register(BuiltInRegistries.ITEM,LANTERN_ID,LANTERN_ITEM);
        LANTERN_ITEM.registerBlocks(Item.BY_BLOCK,LANTERN_ITEM);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.TOOLS_AND_UTILITIES).register(e->{for(var i:TOOLS.values()) e.accept(i);});
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.COMBAT).register(e->{for(var i:ARMOUR.values()) e.accept(i);});
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.FUNCTIONAL_BLOCKS).register(e->e.accept(LANTERN_ITEM));
    }
}
