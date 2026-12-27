package org.realisticworldgen.fabric;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Lifecycle;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.mixin.ProspectorPoolAccessor;
import static org.junit.jupiter.api.Assertions.*;
import static net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool.Projection.RIGID;

class AbandonedProspectorHouseTests {
    @BeforeAll static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    // Record the three accessor writes without requiring a running Mixin environment.
    private static final class Houses extends StructureTemplatePool implements ProspectorPoolAccessor {
        final ObjectArrayList<StructurePoolElement> added = new ObjectArrayList<>();
        int resets;

        Houses(List<Pair<StructurePoolElement,Integer>> entries) {
            super(null, new ArrayList<>(entries));
        }

        @Override public void realisticWorldgen$setProspectorEntries(List<Pair<StructurePoolElement,Integer>> entries) {
            getTemplates().clear();
            getTemplates().addAll(entries);
        }
        @Override public ObjectArrayList<StructurePoolElement> realisticWorldgen$weightedEntries() { return added; }
        @Override public void realisticWorldgen$resetPoolSize(int value) {
            assertEquals(Integer.MIN_VALUE, value);
            resets++;
        }
    }

    private final MappedRegistry<StructureTemplatePool> pools = new MappedRegistry<>(Registries.TEMPLATE_POOL, Lifecycle.stable());

    private Houses put(String id, String template, int weight) {
        var pool = new Houses(template == null ? List.of() :
                List.of(Pair.of(StructurePoolElement.single(template).apply(RIGID), weight)));
        Registry.register(pools, Identifier.parse(id), pool);
        return pool;
    }

    @Test void bothHousePoolsReceiveOnlyTheirOwnWeightedTemplateOnce() {
        var expected = new LinkedHashMap<Houses,Houses>();
        for (String style : List.of("plains", "taiga", "snowy", "savanna", "desert")) {
            for (String variant : List.of("", "zombie/")) {
                String path = "village/" + style + "/" + variant;
                String id = "realistic_worldgen:" + path + "prospector";
                int weight = variant.isEmpty() ? 3 : 7;
                var houses = put("minecraft:" + path + "houses", "test:original", 2);
                expected.put(houses, put(id, id, weight));
            }
        }
        var access = new RegistryAccess.ImmutableRegistryAccess(List.of(pools.freeze()));
        ProspectorHouses.install(access);
        ProspectorHouses.install(access);
        expected.forEach((houses, extension) -> {
            assertEquals(1, extension.getTemplates().size());
            var addition = extension.getTemplates().getFirst();
            assertEquals(2, houses.getTemplates().size());
            assertSame(addition, houses.getTemplates().getLast());
            assertEquals(Collections.nCopies(addition.getSecond(), addition.getFirst()), houses.added);
            assertEquals(1, houses.resets);
        });
    }

    @Test void missingAndDisabledPoolsAndExistingPackWeightsAreLocalToEachVariant() {
        var missing = put("minecraft:village/plains/houses", "test:base", 1);
        var enabled = put("minecraft:village/plains/zombie/houses", "test:base", 1);
        put("realistic_worldgen:village/plains/zombie/prospector", "test:custom", 4);
        var emptyTarget = put("minecraft:village/taiga/zombie/houses", null, 0);
        put("realistic_worldgen:village/taiga/zombie/prospector", "test:taiga", 4);
        var emptySource = put("minecraft:village/desert/zombie/houses", "test:base", 1);
        put("realistic_worldgen:village/desert/zombie/prospector", null, 0);
        var orphan = put("realistic_worldgen:village/snowy/zombie/prospector", "test:snowy", 4);
        var override = put("minecraft:village/savanna/zombie/houses", "test:already_installed", 9);
        put("realistic_worldgen:village/savanna/zombie/prospector", "test:already_installed", 3);

        ProspectorHouses.install(new RegistryAccess.ImmutableRegistryAccess(List.of(pools.freeze())));
        assertEquals(4, enabled.added.size());
        assertEquals(9, override.getTemplates().getFirst().getSecond());
        assertTrue(emptyTarget.getTemplates().isEmpty());
        for (var untouched : List.of(missing, emptyTarget, emptySource, orphan, override)) {
            assertTrue(untouched.added.isEmpty());
            assertEquals(0, untouched.resets);
        }
    }
}
