package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.SharedConstants;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.AdvancementProgress;
import net.minecraft.advancements.triggers.CriteriaTriggers;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RiverObservationTests {
    @Test void nearByIsNotEnough() {
        var ahead=new Vec3(0,0,1);
        assertTrue(RiverObservation.inView(ahead,new Vec3(0,0,24)));
        assertTrue(RiverObservation.inView(ahead,new Vec3(1,-2,6)));
        assertFalse(RiverObservation.inView(ahead,new Vec3(0,0,24.01)));
        assertFalse(RiverObservation.inView(ahead,new Vec3(1,0,1)));
        assertFalse(RiverObservation.inView(ahead,new Vec3(0,0,-2)));
        assertFalse(RiverObservation.inView(ahead,Vec3.ZERO));
    }

    @Test void salmonAwardDecodesAndSurvivesReload() throws IOException {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var ops=RegistryOps.create(JsonOps.INSTANCE,RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY));
        var file=Path.of("src/main/resources/data/realistic_worldgen/advancement/river_life/salmon_falls.json");
        var event=Advancement.CODEC.parse(ops,JsonParser.parseString(Files.readString(file))).getOrThrow();
        assertEquals("minecraft:adventure/root",event.parent().orElseThrow().toString());
        assertSame(CriteriaTriggers.IMPOSSIBLE,event.criteria().get("witnessed").trigger());
        var first=new AdvancementProgress();
        first.update(event.requirements());
        assertFalse(first.isDone());
        assertTrue(first.grantProgress("witnessed"));
        var saved=AdvancementProgress.CODEC.encodeStart(JsonOps.INSTANCE,first).getOrThrow();
        var loaded=AdvancementProgress.CODEC.parse(JsonOps.INSTANCE,saved).getOrThrow();
        loaded.update(event.requirements());
        assertTrue(loaded.isDone());
        assertFalse(loaded.grantProgress("witnessed"));
        assertTrue(loaded.revokeProgress("witnessed"));
        assertTrue(loaded.grantProgress("witnessed"));
    }
}
