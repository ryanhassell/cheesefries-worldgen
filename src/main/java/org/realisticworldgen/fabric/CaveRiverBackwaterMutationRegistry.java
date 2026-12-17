package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.realisticworldgen.planet.CaveRiverBackwaterMutationIndex;
import org.realisticworldgen.planet.CaveRiverStages;

import java.util.*;
import java.util.function.Consumer;

/** Per-level exact-cell registry fed by the final server LevelChunk mutation seam. */
public final class CaveRiverBackwaterMutationRegistry {
    private static final Map<ServerLevel,CaveRiverBackwaterMutationIndex> LEVELS=Collections.synchronizedMap(new WeakHashMap<>());
    private CaveRiverBackwaterMutationRegistry() {}
    public static CaveRiverBackwaterMutationIndex.Registration watch(ServerLevel level,Collection<CaveRiverStages.Cell> cells,Consumer<CaveRiverStages.Cell> listener){Objects.requireNonNull(level);CaveRiverBackwaterMutationIndex index;synchronized(LEVELS){index=LEVELS.computeIfAbsent(level,k->new CaveRiverBackwaterMutationIndex());}var held=index.watch(cells,listener);return ()->{held.close();synchronized(LEVELS){if(index.watchedCells()==0)LEVELS.remove(level,index);}};}
    public static void changed(ServerLevel level,BlockPos pos){CaveRiverBackwaterMutationIndex index;synchronized(LEVELS){index=LEVELS.get(level);}if(index!=null)index.changed(new CaveRiverStages.Cell(pos.getX(),pos.getY(),pos.getZ()));}
}
