package org.realisticworldgen.fabric;

import java.util.HashSet;
import java.util.Set;
import net.minecraft.server.level.ServerLevel;
import org.realisticworldgen.planet.CaveRiverBackwaterMutationIndex.Registration;
import org.realisticworldgen.planet.CaveRiverStages.Cell;

/** A saved wet basin awaiting geometry. Install at level load, before the first fluid tick.
 * While waiting, intercept spread and record external edits, without reading any chunks. */
final class CaveRiverBackwaterRecovery implements AutoCloseable,CaveRiverBackwaterSpread.Owner {
    private final long id;
    private final CaveRiverBackwaterSavedData data;
    private final Set<Cell> sources;
    private final Set<Cell> flows;
    private final Registration edits;
    private Registration spread;

    static CaveRiverBackwaterRecovery open(ServerLevel level,CaveRiverBackwaterSavedData data,long id) {
        var pending=new CaveRiverBackwaterRecovery(data,id,
                (cells,listener)->CaveRiverBackwaterMutationRegistry.watch(level,cells,listener));
        try {
            pending.spread=CaveRiverBackwaterSpread.watch(level,pending.cells(),pending);
            return pending;
        } catch(RuntimeException failure) {
            pending.close();
            throw failure;
        }
    }

    CaveRiverBackwaterRecovery(CaveRiverBackwaterSavedData data,long id,CaveRiverBackwaterService.Watch watch) {
        this.id=id;
        this.data=data;
        var saved=data.get(id);
        sources=new HashSet<>(saved.ownership().generated());
        flows=new HashSet<>(saved.flow().snapshot().generatedFlow());
        if(sources.isEmpty()&&flows.isEmpty())throw new IllegalArgumentException("dry recovery");
        edits=watch.open(cells(),this::changed);
    }

    private Set<Cell> cells() {
        var all=new HashSet<>(sources);
        all.addAll(flows);
        return all;
    }

    private void changed(Cell cell) {
        if(sources.remove(cell)||flows.remove(cell))data.relinquish(id,cell);
    }

    @Override public boolean source(Cell cell){return sources.contains(cell);}
    @Override public boolean flowing(Cell cell){return flows.contains(cell);}
    @Override public boolean spread(Cell from,Cell to,int level){return false;}
    @Override public void close(){
        if(spread!=null)spread.close();
        edits.close();
    }
}
