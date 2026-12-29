package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.equipment.trim.TrimMaterial;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public final class NewOreItems {
    private NewOreItems() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    public static final ResourceKey<TrimMaterial> CHROMIUM_TRIM=ResourceKey.create(Registries.TRIM_MATERIAL,id("chromium"));
    private static final Map<String,Item> BY_ID=new LinkedHashMap<>();
    private static Item make(String path) {
        return make(path,new Item.Properties());
    }
    private static Item make(String path,Item.Properties properties) {
        var item=new Item(properties.setId(ResourceKey.create(Registries.ITEM,id(path))));
        BY_ID.put(path,item);
        return item;
    }

    public static final Item RAW_TIN=make("raw_tin"),RAW_LEAD=make("raw_lead"),RAW_ZINC=make("raw_zinc"),RAW_SILVER=make("raw_silver"),
            RAW_PLATINUM=make("raw_platinum"),RAW_BAUXITE=make("raw_bauxite"),RAW_URANIUM=make("raw_uranium");
    public static final Item TIN_INGOT=make("tin_ingot"),LEAD_INGOT=make("lead_ingot"),ZINC_INGOT=make("zinc_ingot"),SILVER_INGOT=make("silver_ingot"),
            PLATINUM_INGOT=make("platinum_ingot"),BRONZE_INGOT=make("bronze_ingot"),BRASS_INGOT=make("brass_ingot");
    public static final Item TIN_NUGGET=make("tin_nugget"),LEAD_NUGGET=make("lead_nugget"),ZINC_NUGGET=make("zinc_nugget"),SILVER_NUGGET=make("silver_nugget"),
            PLATINUM_NUGGET=make("platinum_nugget"),BRONZE_NUGGET=make("bronze_nugget"),GALLIUM_NUGGET=make("gallium_nugget");
    public static final Item RUBY=make("ruby",FieldMineralTrims.trim(new Item.Properties(),"ruby"));
    public static final Item SAPPHIRE=make("sapphire",FieldMineralTrims.trim(new Item.Properties(),"sapphire"));
    public static final Item GARNET=make("garnet"),
            JADE=make("jade",FieldMineralTrims.trim(new Item.Properties(),"jade")),
            FLUORITE=make("fluorite",FieldMineralTrims.trim(new Item.Properties(),"fluorite")),
            OPAL=make("opal",FieldMineralTrims.trim(new Item.Properties(),"opal")),
            PERIDOT=make("peridot");
    public static final Item SALTPETER=make("saltpeter"),AMBER=make("amber");
    public static final Item RAW_CHROMITE=make("raw_chromite"),CHROMIUM_NUGGET=make("chromium_nugget"),
            CHROMIUM_INGOT=make("chromium_ingot",new Item.Properties().trimMaterial(CHROMIUM_TRIM));

    /** Every item, by path under the mod's namespace, in registration (and creative tab) order. */
    public static Map<String,Item> all() {return Collections.unmodifiableMap(BY_ID);}
    /** The item with this path, or null. */
    public static Item get(String path) {return BY_ID.get(path);}

    private static boolean registered;
    /** Called from WorldgenContent.register next to the ore blocks, so the in-memory tests register the same way the game does. */
    static synchronized void register() {
        if(registered) return;
        registered=true;
        for(var e:BY_ID.entrySet()) Registry.register(BuiltInRegistries.ITEM,id(e.getKey()),e.getValue());
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.INGREDIENTS).register(entries->{for(var item:BY_ID.values()) entries.accept(item);});
    }
}
