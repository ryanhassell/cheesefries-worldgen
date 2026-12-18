package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.realisticworldgen.planet.CaveRiverBackwaterMutationIndex;
import org.realisticworldgen.planet.CaveRiverStages;

import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/** Copy on first/last registration per level. Most game block changes need only the volatile read. */
public final class CaveRiverBackwaterMutationRegistry {
    private static volatile Map<ServerLevel,CaveRiverBackwaterMutationIndex> levels=Map.of();
    private CaveRiverBackwaterMutationRegistry() {}

    public static boolean active(){return !levels.isEmpty();}

    public static synchronized CaveRiverBackwaterMutationIndex.Registration watch(ServerLevel level,
            Collection<CaveRiverStages.Cell> cells,Consumer<CaveRiverStages.Cell> listener) {
        Objects.requireNonNull(level);
        var prior=levels.get(level);
        var index=prior==null?new CaveRiverBackwaterMutationIndex():prior;
        var held=index.watch(cells,listener);
        if(prior==null) {
            var copy=new IdentityHashMap<>(levels);
            copy.put(level,index);
            levels=copy;
        }
        return ()->{
            synchronized(CaveRiverBackwaterMutationRegistry.class) {
                held.close();
                if(index.watchedCells()==0&&levels.get(level)==index) {
                    var copy=new IdentityHashMap<>(levels);
                    copy.remove(level);
                    levels=copy;
                }
            }
        };
    }

    public static void changed(ServerLevel level,BlockPos pos) {
        var index=levels.get(level);
        if(index!=null)index.changed(new CaveRiverStages.Cell(pos.getX(),pos.getY(),pos.getZ()));
    }
}
