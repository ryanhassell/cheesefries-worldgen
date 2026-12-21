package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.minecraft.server.level.ServerLevel;
import org.realisticworldgen.planet.CaveRiverBackwaterFlowOwnership;
import org.realisticworldgen.planet.CaveRiverBackwaterFlowOwnership.Edge;
import org.realisticworldgen.planet.CaveRiverBackwaterFlowOwnership.Graph;
import org.realisticworldgen.planet.CaveRiverBackwaterFlowOwnership.Ledger;
import org.realisticworldgen.planet.CaveRiverBackwaterFlowOwnership.Observed;
import org.realisticworldgen.planet.CaveRiverBackwaterFlowOwnership.Snapshot;
import org.realisticworldgen.planet.CaveRiverBackwaterMutationIndex;
import org.realisticworldgen.planet.CaveRiverBackwaterRuntimeBoundary;
import org.realisticworldgen.planet.CaveRiverBackwaterRuntimeBoundary.Block;
import org.realisticworldgen.planet.CaveRiverBackwaterRuntimeBoundary.LoadedChunk;
import org.realisticworldgen.planet.CaveRiverBackwaterRuntimeBoundary.Runtime;
import org.realisticworldgen.planet.CaveRiverBackwaterRuntimeBoundary.Status;
import org.realisticworldgen.planet.CaveRiverBackwaterState;
import org.realisticworldgen.planet.CaveRiverStages;
import org.realisticworldgen.planet.CaveRiverStages.Cell;

/** One surveyed basin. Server-thread transactions span all of its loaded chunks.
 * Each active session owns its mutation listener and the surveyed outlet guard. */
final class CaveRiverBackwaterService implements AutoCloseable,CaveRiverBackwaterSpread.Owner {
    interface Watch {
        CaveRiverBackwaterMutationIndex.Registration open(Collection<Cell> cells,Consumer<Cell> changed);
    }
    record Commit(Status status,int writes,int withheld) {}
    private static final class InterruptedWrite extends RuntimeException {}
    private record Change(Cell cell,BooleanSupplier undo) {}
    /** Zero is air, 1..15 are exact vanilla flowing levels, -1 protects everything else. */
    interface Outlets {
        int flow(Cell cell);
        boolean changeFlow(Cell cell,int expected,int replacement);
    }
    private final Graph graph;
    private final Outlets outlets;
    private final Set<Cell> lips;

    private final CaveRiverStages.Body body;
    private final CaveRiverBackwaterSavedData data;
    private final LoadedChunk world;
    private final List<Long> chunks;
    private final CaveRiverBackwaterMutationIndex.Registration subscription;
    private Runtime live;
    private boolean closed;
    private CaveRiverBackwaterMutationIndex.Registration spread;

    static CaveRiverBackwaterService open(ServerLevel level,CaveRiverStages.Body body,
                                         CaveRiverBackwaterState.Authority key,long start,Graph graph) {
        Objects.requireNonNull(graph);
        var service=new CaveRiverBackwaterService(body,key,start,
                level.getDataStorage().computeIfAbsent(CaveRiverBackwaterSavedData.TYPE),
                new CaveRiverBackwaterLevelAccess(level),
                (cells,listener)->CaveRiverBackwaterMutationRegistry.watch(level,cells,listener),graph);
        try {
            service.spread=CaveRiverBackwaterSpread.watch(level,graph,service);
            return service;
        } catch(RuntimeException failure) {
            service.close();
            throw failure;
        }
    }

    CaveRiverBackwaterService(CaveRiverStages.Body body,CaveRiverBackwaterState.Authority key,long start,
                              CaveRiverBackwaterSavedData data,LoadedChunk world,Watch watch) {
        this(body,key,start,data,world,watch,null);
    }

    CaveRiverBackwaterService(CaveRiverStages.Body body,CaveRiverBackwaterState.Authority key,long start,
                              CaveRiverBackwaterSavedData data,LoadedChunk world,Watch watch,Graph graph) {
        this.graph=graph;
        outlets=graph==null?null:(Outlets)world;
        lips=graph==null?Set.of():graph.flowCells();
        this.body=body;
        this.data=data;
        this.world=world;
        var saved=data.get(body.id());
        live=saved==null?CaveRiverBackwaterRuntimeBoundary.empty(body,key,start)
                :CaveRiverBackwaterRuntimeBoundary.restore(body,key,saved,graph);
        if(saved==null&&graph!=null)
            live=withFlow(live,CaveRiverBackwaterFlowOwnership.empty(body,graph,key));
        chunks=body.chunks().stream().sorted().toList();
        var cells=body.stages().stream().flatMap(layer->layer.cells().stream()).toList();
        if(chunks.isEmpty())throw new IllegalArgumentException("missing basin chunks");
        for(var cell:cells) {
            long chunk=((long)(cell.x()>>4)<<32)^((cell.z()>>4)&0xffffffffL);
            if(!body.chunks().contains(chunk))throw new IllegalArgumentException("incomplete basin chunk index");
        }
        if(graph!=null) {
            if(!graph.sources().equals(Set.copyOf(cells)))throw new IllegalArgumentException("incomplete source graph");
            cells=new ArrayList<>(cells);
            cells.addAll(lips);
        }
        subscription=Objects.requireNonNull(watch.open(cells,this::changed));
    }

    private void changed(Cell cell) {
        if(closed||live.ownership().playerModified().contains(cell))return;
        var edited=lips.contains(cell)
                ?withFlow(live,CaveRiverBackwaterFlowOwnership.externalMutation(body,graph,live.flow().snapshot(),cell))
                :CaveRiverBackwaterRuntimeBoundary.playerModified(body,live,cell);
        data.put(edited);
        live=edited;
    }

    private Runtime withFlow(Runtime state,Snapshot next) {
        return new Runtime(state.reservoir(),state.ownership(),Ledger.bind(body,graph,next));
    }

    private static long chunkOf(Cell c){return ((long)(c.x()>>4)<<32)^((c.z()>>4)&0xffffffffL);}
    private boolean loaded(Cell c){return world.loaded(c.x()>>4,c.z()>>4);}
    private boolean edited(Cell cell) {
        return live.ownership().playerModified().contains(cell)
                ||live.flow().snapshot().externalTombstones().contains(cell);
    }

    @Override public boolean source(Cell cell){return live.ownership().generated().contains(cell);}
    @Override public boolean flowing(Cell cell){return live.flow().snapshot().generatedFlow().contains(cell);}

    /** Accept only a specific flowing level offered by a witnessed vanilla spread from an
     * owned source. The caller must suppress all other spreads from managed water. */
    @Override public boolean spread(Cell parent,Cell target,int level) {
        if(closed||graph==null||level<1||level>15||!graph.edges().contains(new Edge(parent,target))
                ||!live.ownership().generated().contains(parent)||edited(target)
                ||!loaded(parent)||!loaded(target)||world.observe(parent)!=Block.SOURCE_WATER
                ||outlets.flow(target)!=0)return false;
        var prior=live;
        var chunks=new HashSet<Long>();
        chunks.add(chunkOf(parent));
        chunks.add(chunkOf(target));
        var next=CaveRiverBackwaterFlowOwnership.propagated(body,graph,prior.flow().snapshot(),
                prior.ownership().generated(),new Edge(parent,target),Observed.AIR,Observed.FLOWING_WATER,chunks);
        if(next==prior.flow().snapshot()||!outlets.changeFlow(target,0,level))return false;
        boolean committed=false;
        try {
            if(prior!=live||outlets.flow(target)!=level)return false;
            var pending=withFlow(prior,next);
            data.put(pending);
            live=pending;
            committed=true;
            return true;
        } finally {
            if(!committed&&!edited(target)&&!outlets.changeFlow(target,level,0))
                throw new IllegalStateException("outlet rollback failed at "+target);
        }
    }

    private Runtime drain(Runtime pending,List<Change> written,Runtime prior) {
        var held=pending.flow().snapshot();
        if(held.generatedFlow().isEmpty())return pending;
        var loaded=new HashSet<Long>();
        var seen=new HashMap<Cell,Observed>();
        var levels=new HashMap<Cell,Integer>();
        for(var cell:held.generatedFlow())if(loaded(cell)) {
            loaded.add(chunkOf(cell));
            int level=outlets.flow(cell);
            levels.put(cell,level);
            seen.put(cell,level>0?Observed.FLOWING_WATER:Observed.OTHER);
        }
        var plan=CaveRiverBackwaterFlowOwnership.recede(body,graph,held,pending.ownership().generated(),loaded,seen);
        for(var action:plan.actions()) {
            var cell=action.cell();
            int before=levels.get(cell);
            if(!outlets.changeFlow(cell,before,0))throw new InterruptedWrite();
            written.add(new Change(cell,()->outlets.changeFlow(cell,0,before)));
            if(live!=prior)throw new InterruptedWrite();
        }
        return withFlow(pending,plan.next());
    }

    Runtime snapshot(){return live;}

    /** Supply the delayed liquid anomaly for this interval, after the body's travel lag. */
    Commit advance(long end,double rain) {
        return advance(end,rain,true);
    }

    Commit advance(long end,double rain,boolean current) {
        if(closed)throw new IllegalStateException("closed basin");
        if(!Double.isFinite(rain)||rain<0||rain>1)throw new IllegalArgumentException("invalid basin rain");
        var initial=live.reservoir();
        var forcing=new CaveRiverBackwaterState.Forcing(initial.authority(),initial.tick(),end,
                CaveRiverStages.eventInflowProxyVolumesPerTick(body,rain));
        var next=CaveRiverBackwaterState.advance(body,initial,forcing).state();
        if(current)return reconcile(next,false);
        var stored=new Runtime(next,live.ownership(),live.flow());
        data.put(stored);
        live=stored;
        return new Commit(Status.APPLIED,0,0);
    }

    /** Disabling placement retracts the visible water only. Preserve the upstream weather
     * cursor and mass balance, including while an unloaded chunk waits for cleanup. */
    Commit withdraw() {
        if(closed)throw new IllegalStateException("closed basin");
        return reconcile(live.reservoir(),true);
    }

    /** A remaining full layer is not necessarily a fill. Match the complete-layer
     * threshold in CaveRiverBackwaterOwnership. If every desired cell is already
     * owned or protected, the normal transaction can only withdraw or relinquish. */
    private boolean recessionOnly(Runtime pending) {
        var owned=pending.ownership().generated();
        var protectedCells=pending.ownership().playerModified();
        double remaining=pending.reservoir().storage();
        // No partial recession is possible at full capacity. Keep the cheap
        // deferral for a missing chunk during a full or as-yet unplaced flood.
        if(remaining+1e-9>=body.capacity())return false;
        if(owned.isEmpty()&&pending.flow().snapshot().generatedFlow().isEmpty())return false;
        int retained=0;
        for(var stage:body.stages()) {
            if(remaining+1e-9<stage.cells().size())break;
            remaining-=stage.cells().size();
            for(var cell:stage.cells()) {
                if(owned.contains(cell))retained++;
                else if(!protectedCells.contains(cell))return false;
            }
        }
        return retained<owned.size()||!pending.flow().snapshot().generatedFlow().isEmpty();
    }

    private Commit reconcile(CaveRiverBackwaterState.State next,boolean withdraw) {
        var prior=live;
        var visible=withdraw?CaveRiverBackwaterState.empty(next.authority(),next.tick()):next;
        var pending=new Runtime(visible,live.ownership(),live.flow());
        var written=new ArrayList<Change>();
        int withheld=0;
        var access=new LoadedChunk() {
            public boolean loaded(int x,int z){return world.loaded(x,z);}
            public Block observe(Cell cell){return world.observe(cell);}
            public boolean compareAndSet(Cell cell,Block expected,Block replacement) {
                // Abort the whole transaction before another edit can overwrite a nested
                // change from a neighbour update. The outer journal owns the rollback.
                if(!world.compareAndSet(cell,expected,replacement))throw new InterruptedWrite();
                written.add(new Change(cell,()->world.compareAndSet(cell,replacement,expected)));
                if(live!=prior)throw new InterruptedWrite();
                return true;
            }
        };
        boolean incomplete=false,anyLoaded=false;
        for(long chunk:chunks) {
            if(world.loaded((int)(chunk>>32),(int)chunk))anyLoaded=true;
            else incomplete=true;
        }
        for(var lip:lips) {
            if(loaded(lip))anyLoaded=true;
            else incomplete=true;
        }
        // Never begin a new layer across an unloaded boundary. Recession can still remove
        // loaded cells. Deferred owned sources are retried when their chunks return.
        boolean adding=visible.storage()+1e-9>=body.stages().getFirst().cells().size();
        if(incomplete&&adding&&anyLoaded&&recessionOnly(pending))adding=false;
        if(incomplete&&adding) {
            data.put(pending);
            live=pending;
            return new Commit(Status.UNLOADED,0,0);
        }
        boolean committed=false;
        try {
            for(long chunk:chunks) {
                var result=CaveRiverBackwaterRuntimeBoundary.reconcile(body,pending,
                        (int)(chunk>>32),(int)chunk,access);
                if(result.status()==Status.FAILED_ROLLED_BACK) {
                    return new Commit(Status.FAILED_ROLLED_BACK,0,withheld);
                }
                if(result.status()==Status.UNLOADED) {
                    if(adding)return new Commit(Status.UNLOADED,0,withheld);
                    continue;
                }
                withheld+=result.withheldPlayerCells();
                pending=result.runtime();
            }
            pending=drain(pending,written,prior);
            if(withdraw)pending=new Runtime(next,pending.ownership(),pending.flow());
            if(!pending.equals(prior))data.put(pending);
            live=pending;
            committed=true;
            return new Commit(incomplete?Status.UNLOADED:Status.APPLIED,written.size(),withheld);
        } catch(InterruptedWrite changed) {
            return new Commit(Status.FAILED_ROLLED_BACK,0,withheld);
        } finally {
            if(!committed)for(int i=written.size()-1;i>=0;i--) {
                var change=written.get(i);
                if(edited(change.cell()))continue;
                if(!change.undo().getAsBoolean())
                    throw new IllegalStateException("basin rollback failed at "+change.cell());
            }
        }
    }

    @Override public void close() {
        if(!closed) {
            closed=true;
            if(spread!=null)spread.close();
            subscription.close();
        }
    }
}
