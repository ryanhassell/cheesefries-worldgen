package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.equipment.ArmorMaterial;
import net.minecraft.world.item.equipment.ArmorType;
import net.minecraft.world.item.equipment.EquipmentAsset;
import net.minecraft.world.item.equipment.EquipmentAssets;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;

import java.util.Collection;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

public final class LeadContent {
    private LeadContent() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    public static final TagKey<Item> REPAIRS_LEAD_ARMOR=TagKey.create(Registries.ITEM,id("repairs_lead_armor"));
    public static final ResourceKey<EquipmentAsset> ASSET=ResourceKey.create(EquipmentAssets.ROOT_ID,id("lead"));
    /** Knockback resistance of one worn piece (the proposal's 0.05). */
    public static final float KNOCKBACK_RESISTANCE=0.05F;
    public static final int DURABILITY=15,ENCHANTMENT=8;
    public static final ArmorMaterial ARMOR=new ArmorMaterial(DURABILITY,defense(1,4,5,2,5),ENCHANTMENT,SoundEvents.ARMOR_EQUIP_IRON,0F,KNOCKBACK_RESISTANCE,REPAIRS_LEAD_ARMOR,ASSET);

    private static Map<ArmorType,Integer> defense(int boots,int leggings,int chest,int helmet,int body) {
        var m=new EnumMap<ArmorType,Integer>(ArmorType.class);
        m.put(ArmorType.BOOTS,boots);m.put(ArmorType.LEGGINGS,leggings);m.put(ArmorType.CHESTPLATE,chest);m.put(ArmorType.HELMET,helmet);m.put(ArmorType.BODY,body);
        return m;
    }

    private static final Map<String,Item> ARMOUR=new LinkedHashMap<>();
    private static Item make(String path,ArmorType type) {
        var item=new Item(new Item.Properties().humanoidArmor(ARMOR,type).setId(ResourceKey.create(Registries.ITEM,id(path))));
        ARMOUR.put(path,item);
        return item;
    }
    public static final Item HELMET=make("lead_helmet",ArmorType.HELMET),CHESTPLATE=make("lead_chestplate",ArmorType.CHESTPLATE),
            LEGGINGS=make("lead_leggings",ArmorType.LEGGINGS),BOOTS=make("lead_boots",ArmorType.BOOTS);

    /** The four pieces by path, in registration order. */
    public static Map<String,Item> armour() {return java.util.Collections.unmodifiableMap(ARMOUR);}

    // ---------------------------------------------------------------- radiation shield (read by NO-13; nothing reads it yet)

    /** Each worn lead piece cuts the dose by this many percent; four cut 80. */
    public static final int SHIELD_PERCENT_PER_PIECE=20;
    /** NO-12a, a pure function. The share of radiation a wearer of {@code leadPieces} lead armour pieces is shielded from: 0.20 a worn
     *  piece, 0.80 for all four (a count over 4 counts as 4, below 0 as 0). NOTHING READS THIS YET: it is the stub NO-13's
     *  {@code RadiationService} will call as {@code dose * (1 - shield)}. */
    public static double radiationShield(int leadPieces) {
        return Math.max(0,Math.min(4,leadPieces))*SHIELD_PERCENT_PER_PIECE/100.0;
    }
    /** The same, from the items worn (any order, other items ignored): each distinct lead piece counts once. */
    public static double radiationShield(Collection<? extends Item> worn) {
        var seen=new HashSet<Item>();
        for(var item:worn) if(ARMOUR.containsValue(item)) seen.add(item);
        return radiationShield(seen.size());
    }

    // ---------------------------------------------------------------- the chest

    public static final Identifier CHEST_ID=id("lead_lined_chest");
    public static final LeadLinedChestBlock CHEST=new LeadLinedChestBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,CHEST_ID)).mapColor(MapColor.COLOR_GRAY).strength(3F,6F).sound(BlockSoundSets.METAL));
    public static final BlockEntityType<LeadLinedChestBlockEntity> CHEST_ENTITY=new BlockEntityType<>(LeadLinedChestBlockEntity::new,Set.of(CHEST));
    /** The block item: its tooltip says the chest is lined with lead. It stacks to 1 like the shulker box: two chests holding different
     *  things would otherwise be one stack with one CONTAINER component. */
    public static final BlockItem CHEST_ITEM=new BlockItem(CHEST,
            new Item.Properties().setId(ResourceKey.create(Registries.ITEM,CHEST_ID)).useBlockDescriptionPrefix().stacksTo(1)) {
        /** Out of shulker boxes, bundles and the chest's own slots: a chest holding chests would nest without limit. */
        @Override public boolean canFitInsideContainerItems() {return false;}
        @Override public void appendHoverText(ItemStack stack,Item.TooltipContext context,TooltipDisplay display,Consumer<Component> lines,TooltipFlag flag) {
            super.appendHoverText(stack,context,display,lines,flag);
            lines.accept(Component.translatable("tooltip.realistic_worldgen.lead_lined_chest"));
        }
    };

    private static boolean registered;
    /** Called from WorldgenContent.register next to BronzeContent, so the in-memory tests register the same way the game does. */
    static synchronized void register() {
        if(registered) return;
        registered=true;
        for(var e:ARMOUR.entrySet()) Registry.register(BuiltInRegistries.ITEM,id(e.getKey()),e.getValue());
        Registry.register(BuiltInRegistries.BLOCK,CHEST_ID,CHEST);
        Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE,CHEST_ID,CHEST_ENTITY);
        Registry.register(BuiltInRegistries.ITEM,CHEST_ID,CHEST_ITEM);
        CHEST_ITEM.registerBlocks(Item.BY_BLOCK,CHEST_ITEM);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.COMBAT).register(e->{for(var i:ARMOUR.values()) e.accept(i);});
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.FUNCTIONAL_BLOCKS).register(e->e.accept(CHEST_ITEM));
    }
}
