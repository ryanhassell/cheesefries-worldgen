package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.consume_effects.ApplyStatusEffectsConsumeEffect;
import net.minecraft.world.item.consume_effects.RemoveStatusEffectsConsumeEffect;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class CalamineTests {
    @BeforeAll static void init() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void onlyACompletedApplicationClearsPoisonAndCoatsOnce() {
        var holder = Holder.direct(Calamine.coating());
        var use = Calamine.application(holder);
        assertEquals(32, use.consumeTicks());
        assertEquals(ItemUseAnimation.BRUSH, use.animation());
        assertFalse(use.hasConsumeParticles());
        assertEquals(2, use.onConsumeEffects().size());
        var remove = assertInstanceOf(RemoveStatusEffectsConsumeEffect.class, use.onConsumeEffects().get(0));
        assertEquals(List.of(MobEffects.POISON), remove.effects().stream().toList());
        var apply = assertInstanceOf(ApplyStatusEffectsConsumeEffect.class, use.onConsumeEffects().get(1));
        assertEquals(1.0F, apply.probability());
        assertEquals(1, apply.effects().size());
        var coat = apply.effects().getFirst();
        assertSame(holder, coat.getEffect());
        assertEquals(2400, coat.getDuration());
        assertEquals(0, coat.getAmplifier());
        assertFalse(coat.isVisible());
        assertTrue(coat.showIcon());
    }

    @Test void halvesNewBurnDurationWithoutGrantingImmunity() {
        var time = new AttributeInstance(Attributes.BURNING_TIME, ignored -> {});
        time.setBaseValue(0.75);
        Calamine.coating().createModifiers(0, (attribute, modifier) -> {
            assertSame(Attributes.BURNING_TIME, attribute);
            assertEquals(Calamine.ID, modifier.id());
            time.addTransientModifier(modifier);
        });
        assertEquals(0.375, time.getValue());
        time.removeModifier(Calamine.ID);
        assertEquals(0.75, time.getValue());
    }

    @Test void recipeOnlyUsesTheExistingSampleAndHoney() throws IOException {
        var zinc = Identifier.parse("realistic_worldgen:zinc_nugget");
        assertEquals("zinc", SampleCatalog.family(zinc));
        assertNull(SampleCatalog.family(Calamine.ID));
        var path = "/data/realistic_worldgen/recipe/calamine_salve.json";
        try (var in = getClass().getResourceAsStream(path)) {
            assertNotNull(in);
            var json = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            assertEquals(JsonParser.parseString("""
                    {"type":"minecraft:crafting_shapeless","category":"misc",
                     "ingredients":["realistic_worldgen:zinc_nugget","minecraft:honey_bottle"],
                     "result":{"id":"realistic_worldgen:calamine_salve"}}
                    """), json);
        }
    }
}
