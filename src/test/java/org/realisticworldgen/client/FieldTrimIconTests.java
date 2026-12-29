package org.realisticworldgen.client;

import java.util.List;
import java.util.Optional;
import net.minecraft.SharedConstants;
import net.minecraft.client.color.item.Dye;
import net.minecraft.client.renderer.item.ClientItem;
import net.minecraft.client.renderer.item.CuboidItemModelWrapper;
import net.minecraft.client.renderer.item.SelectItemModel;
import net.minecraft.client.renderer.item.properties.select.TrimMaterialProperty;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FieldTrimIconTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void preservePackCaseLeatherDyeFallbackAndRepeatedReloads() {
        var id = Identifier.parse("leather_helmet");
        var base = new CuboidItemModelWrapper.Unbaked(id.withPrefix("item/"), Optional.empty(), List.of(new Dye(0x996633)));
        var chromium = ResourceKey.create(Registries.TRIM_MATERIAL, Identifier.parse("realistic_worldgen:chromium"));
        var special = new SelectItemModel.SwitchCase<>(List.of(chromium), base);
        var iron = ResourceKey.create(Registries.TRIM_MATERIAL, Identifier.parse("iron"));
        var vanilla = new SelectItemModel.SwitchCase<>(List.of(iron), base);
        var supplied = new SelectItemModel.Unbaked(Optional.empty(),
                new SelectItemModel.UnbakedSwitch<>(new TrimMaterialProperty(), List.of(vanilla, special)), Optional.of(base));
        var input = new ClientItem(supplied, ClientItem.Properties.DEFAULT);
        var result = ChromiumTrimModels.extend(id, input);
        var selector = assertInstanceOf(SelectItemModel.Unbaked.class, result.model());
        assertSame(base, selector.fallback().orElseThrow());
        var cases = selector.unbakedSwitch().cases();
        assertEquals(15, cases.size());
        assertSame(vanilla, cases.getFirst());
        assertSame(special, cases.get(1));
        for (var name : List.of("nickel", "ilmenite", "apatite", "scheelite",
                "kyanite", "rhodochrosite", "topaz", "tourmaline", "ruby", "sapphire", "jade", "opal", "fluorite")) {
            var key = ResourceKey.create(Registries.TRIM_MATERIAL, Identifier.parse("realistic_worldgen:" + name));
            var entry = cases.stream().filter(c -> c.values().contains(key)).findFirst().orElseThrow();
            var icon = assertInstanceOf(CuboidItemModelWrapper.Unbaked.class, entry.model());
            assertEquals("realistic_worldgen:item/" + name + "_trim/leather_helmet", icon.model().toString());
            assertEquals(base.tints(), icon.tints());
        }
        assertSame(result, ChromiumTrimModels.extend(id, result));
    }

    @Test void plainIconsAreExtendedOnlyForKnownArmourAndStockGeometry() {
        for (var path : List.of("iron_chestplate", "turtle_helmet", "realistic_worldgen:lead_boots",
                "realistic_worldgen:bronze_leggings", "stick", "other:iron_chestplate", "turtle_boots")) {
            var id = Identifier.parse(path);
            var base = new CuboidItemModelWrapper.Unbaked(id.withPrefix("item/"), Optional.empty(), List.of());
            var item = new ClientItem(base, ClientItem.Properties.DEFAULT);
            var result = ChromiumTrimModels.extend(id, item);
            if (path.equals("stick") || path.startsWith("other:") || path.equals("turtle_boots")) {
                assertSame(item, result);
            } else {
                var selector = assertInstanceOf(SelectItemModel.Unbaked.class, result.model());
                assertEquals(14, selector.unbakedSwitch().cases().size());
                assertSame(base, selector.fallback().orElseThrow());
            }
            assertSame(item, ChromiumTrimModels.extend(Identifier.parse("diamond_helmet"), item));
        }
    }
}
