package org.realisticworldgen.fabric;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ProtoChunk;

/** World owner permission is separate from the generator codec. A running generator never changes mode. */
final class PocketAccess {
    enum Mode { PRESET_ON, PRESET_OFF, UNAVAILABLE, LEGACY, ENABLED }

    final Mode mode;
    private final Path manifest;
    private final Path marker;
    private final byte[] identity;
    private boolean next;
    // Only opted-in worlds need this short-lived proof. Keys are chunk instances, not coordinates.
    private final WeakHashMap<ChunkAccess,Boolean> fresh = new WeakHashMap<>();

    private PocketAccess(Mode mode, Path manifest, byte[] identity) {
        this.mode = mode;
        this.manifest = manifest;
        this.marker = manifest == null ? null : marker(manifest);
        this.identity = identity;
        next = mode == Mode.ENABLED;
    }

    static PocketAccess open(Path manifest, boolean existingWorld, Optional<Boolean> preset) {
        if (preset.isPresent())
            return new PocketAccess(preset.get() ? Mode.PRESET_ON : Mode.PRESET_OFF, null, null);
        if (existingWorld && manifest != null) {
            try {
                // The generator has already checked this dimension's manifest, snapshot and materials.
                var identity = identity(manifest);
                return new PocketAccess(read(marker(manifest), identity) ? Mode.ENABLED : Mode.LEGACY, manifest, identity);
            } catch (IOException e) {
                RealisticWorldgen.LOGGER.warn("Cannot verify the brushable pocket opt-in. Keeping it off.", e);
            }
        }
        return new PocketAccess(Mode.UNAVAILABLE, null, null);
    }

    private static Path marker(Path manifest) {
        return manifest.resolveSibling(manifest.getFileName() + ".greisen-pockets");
    }

    private static byte[] identity(Path manifest) throws IOException {
        try (var in = Files.newInputStream(manifest, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = in.readNBytes(65537);
            if (bytes.length == 0 || bytes.length > 65536) throw new IOException("Invalid planet manifest size");
            return ("pockets-v1\n" + manifest.getFileName() + "\n" + UUID.nameUUIDFromBytes(bytes) + "\n")
                    .getBytes(StandardCharsets.UTF_8);
        }
    }

    private static boolean read(Path marker, byte[] identity) throws IOException {
        BasicFileAttributes attrs;
        try {
            attrs = Files.readAttributes(marker, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException absent) {
            return false;
        }
        if (attrs.isRegularFile() && !attrs.isSymbolicLink() && attrs.size() == identity.length) {
            try (var in = Files.newInputStream(marker, LinkOption.NOFOLLOW_LINKS)) {
                if (Arrays.equals(identity, in.readNBytes(identity.length + 1))) return true;
            }
        }
        throw new IOException("Unexpected pocket permission record");
    }

    boolean editable() { return mode == Mode.LEGACY || mode == Mode.ENABLED; }
    boolean next() { return next; }

    /** Server thread only. Never replace an unknown file or delete a different owner's record. */
    boolean schedule(boolean enable) throws IOException {
        if (!editable() || enable == next) return false;
        if (!Arrays.equals(identity, identity(manifest)) || read(marker, identity) != next)
            throw new IOException("Planet or pocket permission changed outside the server");
        if (enable) {
            Files.write(marker, identity, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, StandardOpenOption.SYNC);
        } else {
            Files.delete(marker);
        }
        next = enable;
        return true;
    }

    /** Combine the existing raw read with the successful parse path, before vanilla's failure recovery.
     * A saved partial chunk, an invalid record parsed as empty, and a failed read all stay excluded. */
    <T extends ChunkAccess> CompletableFuture<T> track(CompletableFuture<Optional<net.minecraft.nbt.CompoundTag>> read,
                                                       CompletableFuture<T> loaded) {
        if (mode != Mode.ENABLED) return loaded;
        return loaded.thenCombine(read, (chunk, record) -> {
            if (record.isEmpty() && chunk.getClass() == ProtoChunk.class && !chunk.isUpgrading()
                    && chunk.getBlendingData() == null) {
                synchronized (fresh) { fresh.put(chunk, Boolean.TRUE); }
            }
            return chunk;
        });
    }

    boolean allow(ChunkAccess chunk) {
        if (mode == Mode.PRESET_ON) return true;
        if (mode != Mode.ENABLED) return false;
        synchronized (fresh) {
            return fresh.remove(chunk) != null && !chunk.isUpgrading() && chunk.getBlendingData() == null;
        }
    }
}
