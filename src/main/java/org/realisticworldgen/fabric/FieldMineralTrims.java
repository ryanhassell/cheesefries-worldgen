package org.realisticworldgen.fabric;

import java.util.List;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.equipment.trim.TrimMaterial;

/** Shared material keys for field specimens, smithing and item icons. */
public final class FieldMineralTrims {
    private FieldMineralTrims() {}

    private static ResourceKey<TrimMaterial> key(String path) {
        return ResourceKey.create(Registries.TRIM_MATERIAL, Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, path));
    }

    public static final List<ResourceKey<TrimMaterial>> MATERIALS = List.of(
            key("nickel"), key("ilmenite"), key("apatite"), key("scheelite"),
            key("kyanite"), key("rhodochrosite"), key("topaz"), key("tourmaline"),
            key("ruby"), key("sapphire"), key("jade"), key("opal"), key("fluorite"));

    /** Only the four additional loose gems can be used directly as trim additives. */
    public static Item.Properties sample(Item.Properties properties, String mineral) {
        return switch (mineral) {
            case "kyanite", "rhodochrosite", "topaz", "tourmaline" -> trim(properties, mineral);
            default -> properties;
        };
    }

    public static Item.Properties trim(Item.Properties properties, String material) {
        var id = key(material);
        if (!MATERIALS.contains(id)) throw new IllegalArgumentException("Unknown field trim " + material);
        return properties.trimMaterial(id);
    }
}
