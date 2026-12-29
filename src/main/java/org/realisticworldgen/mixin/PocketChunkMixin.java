package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import org.realisticworldgen.fabric.PlanetChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Keep the result of this very load, without a second disk read or a coordinate cache.
 * In 26.4.1 thenApplyAsync #0 parses the tag, #1 builds the chunk, then exceptionallyAsync recovers. */
@Mixin(ChunkMap.class)
abstract class PocketChunkMixin {
    @Shadow protected abstract ChunkGenerator generator();

    @ModifyExpressionValue(method="scheduleChunkLoad", at=@At(value="INVOKE",
            target="Lnet/minecraft/server/level/ChunkMap;readChunk(Lnet/minecraft/world/level/ChunkPos;)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<Optional<CompoundTag>> cheesefries$pocketRead(CompletableFuture<Optional<CompoundTag>> read,
            @Share("pocketRead") LocalRef<CompletableFuture<Optional<CompoundTag>>> raw) {
        raw.set(read);
        return read;
    }

    @ModifyExpressionValue(method="scheduleChunkLoad", at=@At(value="INVOKE", ordinal=1,
            target="Ljava/util/concurrent/CompletableFuture;thenApplyAsync(Ljava/util/function/Function;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<ChunkAccess> cheesefries$pocketLoad(CompletableFuture<ChunkAccess> loaded,
            @Share("pocketRead") LocalRef<CompletableFuture<Optional<CompoundTag>>> raw) {
        return generator() instanceof PlanetChunkGenerator planet ? planet.trackPocketChunk(raw.get(), loaded) : loaded;
    }
}
