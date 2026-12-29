package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PlatinumPlatingTests {
    private static final Path ROOT = Path.of("src/main/resources");

    @BeforeAll static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var ref = Items.IRON_PICKAXE.builtInRegistryHolder();
        if (!ref.areComponentsBound()) ref.bindComponents(DataComponents.COMMON_ITEM_COMPONENTS);
    }

    private static ItemStack tool() {
        var pick = new ItemStack(Items.IRON_PICKAXE);
        pick.set(DataComponents.MAX_STACK_SIZE, 1);
        pick.set(DataComponents.MAX_DAMAGE, 500);
        pick.set(DataComponents.DAMAGE, 233);
        pick.set(DataComponents.REPAIR_COST, 15);
        pick.set(DataComponents.CUSTOM_NAME, Component.literal("Prospector"));
        return pick;
    }

    @Test void previewAddsOnlyTheMarkerToACopy() {
        var gear = tool();
        CustomData.update(DataComponents.CUSTOM_DATA, gear, tag -> tag.putString("example:owner", "retained"));
        var before = gear.copy();
        var out = PlatinumPlating.platedCopy(gear);
        assertTrue(ItemStack.matches(before, gear));
        assertFalse(PlatinumPlating.plated(gear));
        assertTrue(PlatinumPlating.plated(out));
        assertFalse(out.has(DataComponents.DAMAGE_RESISTANT));
        CustomData.update(DataComponents.CUSTOM_DATA, out, tag -> tag.remove("realistic_worldgen:platinum_plated"));
        assertTrue(ItemStack.matches(before, out));
    }

    @Test void damageAndPriorWorkSurviveTheItemCodec() {
        var ops = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY).createSerializationContext(JsonOps.INSTANCE);
        var gear = PlatinumPlating.platedCopy(tool());
        var saved = ItemStack.CODEC.encodeStart(ops, gear).getOrThrow();
        var loaded = ItemStack.CODEC.parse(ops, saved).getOrThrow();
        assertTrue(ItemStack.matches(gear, loaded));
        assertTrue(PlatinumPlating.plated(loaded));
        assertEquals(233, loaded.getDamageValue());
        assertEquals(500, loaded.getMaxDamage());
        assertEquals(15, loaded.get(DataComponents.REPAIR_COST).intValue());
        CustomData.update(DataComponents.CUSTOM_DATA, loaded, tag -> tag.putBoolean("realistic_worldgen:platinum_plated", false));
        assertFalse(PlatinumPlating.plated(loaded));
    }

    @Test void bothLavaCallbacksAndOnlyARefinedIngredient() throws Exception {
        for (var method : new String[]{"lavaIgnite", "lavaHurt"}) {
            var target = ItemEntity.class.getMethod(method);
            assertEquals(Entity.class, target.getDeclaringClass());
            assertEquals(void.class, target.getReturnType());
        }
        var mixins = JsonParser.parseString(Files.readString(ROOT.resolve("realistic_worldgen.mixins.json")))
                .getAsJsonObject().getAsJsonArray("mixins");
        assertEquals(1, mixins.asList().stream().filter(m -> m.getAsString().equals("PlatinumLavaMixin")).count());
        var recipe = ROOT.resolve("data/realistic_worldgen/recipe/platinum_plating.json");
        assertEquals("realistic_worldgen:platinum_plating",
                JsonParser.parseString(Files.readString(recipe)).getAsJsonObject().get("type").getAsString());
        assertNull(SampleCatalog.family(Identifier.parse("realistic_worldgen:platinum_ingot")));
        assertEquals("platinum", SampleCatalog.family(Identifier.parse("realistic_worldgen:raw_platinum")));
        assertEquals("platinum", SampleCatalog.family(Identifier.parse("realistic_worldgen:platinum_nugget")));
    }
}
