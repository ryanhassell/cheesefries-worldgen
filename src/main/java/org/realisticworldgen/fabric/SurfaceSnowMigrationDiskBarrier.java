package org.realisticworldgen.fabric;

import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.SavedDataStorage;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;

/** Verifies the actual files after Minecraft's asynchronous save, which itself can swallow I/O failures. */
final class SurfaceSnowMigrationDiskBarrier {
    private record Slot<T extends SavedData>(SavedDataType<T> type,T original,Tag expected) {
        static <T extends SavedData> Slot<T> capture(SavedDataStorage storage,SavedDataType<T> type) {
            var value=storage.computeIfAbsent(type);
            var tag=type.codec().encodeStart(NbtOps.INSTANCE,value).getOrThrow();
            value.setDirty(); // Ensure scheduleSave includes this exact checkpoint even after a prior failed write.
            return new Slot<>(type,value,tag);
        }
        T read(Path folder) throws IOException {
            Path root=folder.toAbsolutePath().normalize();
            Path file=type.id().withSuffix(".dat").resolveAgainst(root).normalize();
            if(!file.startsWith(root))throw new IOException("snow checkpoint path escaped dimension storage");
            var rootTag=NbtIo.readCompressed(file,NbtAccounter.unlimitedHeap());
            Tag actual=rootTag.get("data");
            if(!expected.equals(actual))throw new IOException("snow checkpoint readback differs: "+type.id());
            return type.codec().parse(NbtOps.INSTANCE,actual).getOrThrow();
        }
        void verifyUnchanged(SavedDataStorage storage) {
            var current=storage.get(type);
            if(current!=original||!expected.equals(type.codec().encodeStart(NbtOps.INSTANCE,current).getOrThrow()))
                throw new IllegalStateException("snow checkpoint changed during disk verification: "+type.id());
        }
    }
    private record Decoded<T extends SavedData>(Slot<T> slot,T value) {
        void install(SavedDataStorage storage){storage.set(slot.type(),value);value.setDirty(false);}
    }
    record Verified(List<Decoded<?>> values) {
        Verified {values=List.copyOf(values);}
        /** All four comparisons precede any replacement; no intervening mutation can be overwritten. */
        void accept(SavedDataStorage storage) {
            for(var value:values)value.slot().verifyUnchanged(storage);
            for(var value:values)value.install(storage);
        }
    }
    private SurfaceSnowMigrationDiskBarrier() {}

    static CompletableFuture<Verified> saveAndVerify(ServerLevel level,Executor reader) {
        if(level==null||!level.getServer().isSameThread())
            throw new IllegalArgumentException("snow disk capture requires the level server thread");
        Path folder=DimensionType.getStorageFolder(level.dimension(),level.getServer().getWorldPath(LevelResource.ROOT))
                .resolve("data");
        return saveAndVerify(level.getDataStorage(),folder,reader);
    }

    static CompletableFuture<Verified> saveAndVerify(SavedDataStorage storage,Path folder,Executor reader) {
        if(storage==null||folder==null||reader==null)throw new IllegalArgumentException("missing snow disk barrier input");
        List<Slot<?>> slots=List.of(Slot.capture(storage,SurfaceSnowMigrationJournalSavedData.TYPE),
                Slot.capture(storage,SurfaceSnowSavedData.TYPE),Slot.capture(storage,SurfaceSnowMarkerSavedData.TYPE),
                Slot.capture(storage,SurfaceRiverFlowSavedData.TYPE));
        return storage.scheduleSave().thenApplyAsync(ignored->{
            var decoded=new java.util.ArrayList<Decoded<?>>();
            for(var slot:slots)decoded.add(read(slot,folder));
            return new Verified(decoded);
        },reader);
    }

    private static <T extends SavedData> Decoded<T> read(Slot<T> slot,Path folder) {
        try{return new Decoded<>(slot,slot.read(folder));}
        catch(IOException failure){throw new CompletionException(failure);}
    }
}
