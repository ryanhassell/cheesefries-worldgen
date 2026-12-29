package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.serialization.JsonOps;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import net.minecraft.SharedConstants;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.realisticworldgen.fabric.PlanetChunkGenerator.MineralBeds;
import static org.junit.jupiter.api.Assertions.*;

class PocketAccessTests {
    @TempDir Path dir;

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void pocketChoicesExposeSerializableVanillaPermissions() {
        var node = PocketCommands.tree().build();
        for (String choice : java.util.List.of("enable", "disable")) {
            var command = node.getChild(choice);
            assertInstanceOf(net.minecraft.server.permissions.PermissionProviderCheck.class,
                    command.getRequirement());
            assertNotNull(command.getChild("confirm").getCommand());
        }
    }

    private static ProtoChunk chunk() {
        return new ProtoChunk(new ChunkPos(-3, 1), UpgradeData.EMPTY, LevelHeightAccessor.create(0, 0), null, null);
    }

    private static PocketAccess open(Path path) {
        return PocketAccess.open(path, true, Optional.empty());
    }

    @Test void keepExplicitFalseDistinctFromAnOldGenerator() throws IOException {
        var codec = MineralBeds.CODEC.codec();
        var original = new JsonObject();
        original.addProperty("kaolin_pockets", true);
        var legacy = codec.parse(JsonOps.INSTANCE, original).getOrThrow();
        assertEquals(Optional.empty(), legacy.pocketSetting());
        assertEquals(original, codec.encodeStart(JsonOps.INSTANCE, legacy).getOrThrow());
        var path = Files.writeString(dir.resolve("a.rwp"), "manifest");
        assertTrue(open(path).schedule(true));
        for (boolean on : new boolean[]{false, true}) {
            original.addProperty("greisen_pockets", on);
            var beds = codec.parse(JsonOps.INSTANCE, original).getOrThrow();
            assertEquals(Optional.of(on), beds.pocketSetting());
            assertEquals(original, codec.encodeStart(JsonOps.INSTANCE, beds).getOrThrow());
            var locked = PocketAccess.open(path, true, beds.pocketSetting());
            assertEquals(on, locked.allow(chunk()));
            assertFalse(locked.editable());
            assertFalse(locked.schedule(!on));
        }
        assertFalse(PocketAccess.open(path, false, Optional.empty()).editable());
    }

    @Test void eachDimensionKeepsItsOwnRestartDecision() throws IOException {
        var path = Files.writeString(dir.resolve("a.rwp"), "planet");
        var other = Files.writeString(dir.resolve("b.rwp"), "planet");
        var off = open(path);
        assertEquals(PocketAccess.Mode.LEGACY, off.mode);
        assertFalse(off.next());
        assertTrue(off.schedule(true));
        assertFalse(off.schedule(true));
        assertFalse(off.allow(chunk()));
        assertTrue(PocketCommands.status(off).contains("off now, on after restart"));
        assertEquals(PocketAccess.Mode.LEGACY, open(other).mode);
        assertTrue(off.schedule(false));
        assertEquals(PocketAccess.Mode.LEGACY, open(path).mode);
        assertTrue(off.schedule(true));
        var session = open(path);
        assertEquals(PocketAccess.Mode.ENABLED, session.mode);
        assertTrue(session.schedule(false));
        assertTrue(PocketCommands.status(session).contains("on now, off after restart"));
        assertEquals(PocketAccess.Mode.LEGACY, open(path).mode);
        assertEquals("planet", Files.readString(path));
    }

    @Test void aPartialRestoreOrEditedMarkerCannotGrantPermission() throws IOException {
        var path = Files.writeString(dir.resolve("a.rwp"), "planet");
        var other = Files.writeString(dir.resolve("b.rwp"), "planet");
        var off = open(path);
        assertTrue(off.schedule(true));
        var marker = dir.resolve("a.rwp.greisen-pockets");
        Files.copy(marker, dir.resolve("b.rwp.greisen-pockets"));
        assertEquals(PocketAccess.Mode.UNAVAILABLE, open(other).mode);
        Files.writeString(path, "different planet");
        assertThrows(IOException.class, () -> off.schedule(false));
        assertEquals(PocketAccess.Mode.UNAVAILABLE, open(path).mode);
        Files.writeString(path, "planet");
        Files.writeString(marker, "unsupported");
        assertThrows(IOException.class, () -> off.schedule(false));
        var refused = open(path);
        assertFalse(refused.editable());
        assertFalse(refused.allow(chunk()));
        assertEquals("unsupported", Files.readString(marker));
    }

    @Test void onlyTheSuccessfulNewChunkCanUseTheProofOnce() throws IOException {
        var path = Files.writeString(dir.resolve("a.rwp"), "planet");
        var old = open(path);
        var empty = CompletableFuture.completedFuture(Optional.<CompoundTag>empty());
        var fresh = chunk();
        var load = CompletableFuture.completedFuture(fresh);
        assertTrue(old.schedule(true));
        assertSame(load, old.track(empty, load));
        assertFalse(old.allow(fresh));

        var session = open(path);
        var saved = CompletableFuture.completedFuture(Optional.of(new CompoundTag()));
        var samePosition = chunk();
        assertSame(samePosition, session.track(saved, CompletableFuture.completedFuture(samePosition)).join());
        assertFalse(session.allow(samePosition));
        var pending = new CompletableFuture<ProtoChunk>();
        var check = session.track(empty, pending);
        assertFalse(check.isDone());
        assertTrue(pending.complete(fresh));
        assertSame(fresh, check.join());
        assertFalse(session.allow(samePosition));
        assertFalse(open(path).allow(fresh));
        assertTrue(session.allow(fresh));
        assertFalse(session.allow(fresh));
        assertThrows(CompletionException.class, () -> session.track(
                CompletableFuture.failedFuture(new IOException()), load).join());
        assertThrows(CompletionException.class, () -> session.track(
                empty, CompletableFuture.failedFuture(new IOException())).join());
        assertFalse(session.allow(fresh));
    }

    @Test void commandsOfferStatusAndSeparateConfirmations() {
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        var root = dispatcher.register(PlanetCommands.tree()).getChild("pockets");
        assertNotNull(root.getCommand());
        assertNotNull(root.getChild("status").getCommand());
        for (String key : new String[]{"enable","disable"}) {
            var preview = root.getChild(key);
            assertNotNull(preview.getCommand());
            assertNotNull(preview.getChild("confirm").getCommand());
        }
    }
}
