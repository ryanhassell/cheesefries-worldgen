package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.progress.LevelLoadListener;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.structure.placement.ConcentricRingsStructurePlacement;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.PlanetProgress;
import java.util.HashSet;
import java.util.List;

/** R472. The server's half of the planet world's loading screen: the stages the game adds to the planet model's own, each
 *  published into {@link PlanetProgress} from the thread doing the work, and nothing else. Runs on a dedicated server
 *  exactly as in a single-player one, where it logs every stage; it never touches a client class. */
public final class LoadingProgress {
    private LoadingProgress() {}

    /** The planet is built, or read back. A planet read from its snapshot ran none of the model's stages, so they are marked
     *  done as read; then a watch starts on the landforms the game builds lazily over it. */
    static void planetReady(PlanetProgress progress,PlanetModel model) {
        var stages=progress.stages();
        for(var stage:PlanetProgress.Stage.values()) {
            if(!stage.planet||stages.get(stage.ordinal()).state()!=PlanetProgress.State.PENDING) continue;
            progress.detail(stage,"Read from the saved planet");progress.finish(stage);
        }
        model.publish(progress);
        watchLandforms(progress,model);
    }

    /** Every landform sited over the finished ground is built lazily, by whichever thread first asks for it: the stronghold
     *  searches, the spawn chunk's biomes and features. Counted by looking, every quarter second, at which of them exist,
     *  on a thread of its own, so the builders are not touched at all. Ends when the world is ready. */
    static void watchLandforms(PlanetProgress progress,PlanetModel model) {
        int all=PlanetModel.landformCount();
        progress.total(PlanetProgress.Stage.SITES,all);
        var watch=new Thread(()->{
            var seen=new HashSet<String>();
            while(!progress.closed()) {
                List<String> built=model.landformsBuilt();
                if(built.size()>seen.size()) {
                    for(var name:built) if(seen.add(name)) progress.detail(PlanetProgress.Stage.SITES,name);
                    progress.progress(PlanetProgress.Stage.SITES,built.size(),all);
                    if(built.size()>=all) {progress.finish(PlanetProgress.Stage.SITES);return;}
                }
                try {Thread.sleep(250);} catch(InterruptedException e) {return;}
            }
        },"rwg-loading-landforms");
        watch.setDaemon(true);watch.start();
    }

    /** How many stronghold searches the rings will run: the counts of every concentric ring placement the world has. */
    static void strongholds(PlanetProgress progress,ChunkGeneratorStructureState state) {
        int rings=0;
        for(var set:state.possibleStructureSets())
            if(set.value().placement() instanceof ConcentricRingsStructurePlacement placement) rings+=placement.count();
        progress.total(PlanetProgress.Stage.STRONGHOLDS,rings);
        if(rings==0) {progress.detail(PlanetProgress.Stage.STRONGHOLDS,"None on this planet");progress.finish(PlanetProgress.Stage.STRONGHOLDS);}
    }
    /** A stronghold search has begun (the biome source's search over its square). */
    public static PlanetProgress strongholdSearch() {
        var progress=PlanetProgress.current();
        if(progress==null||done(progress,PlanetProgress.Stage.STRONGHOLDS)) return null;
        progress.begin(PlanetProgress.Stage.STRONGHOLDS);
        return progress;
    }
    /** And ended. Deliberately NOT told where it chose: see PlanetProgress. */
    public static void strongholdPlaced(PlanetProgress progress) {
        if(progress==null||done(progress,PlanetProgress.Stage.STRONGHOLDS)) return;
        // The count moves; where the ring landed is not shown and not kept. See PlanetProgress.
        progress.increment(PlanetProgress.Stage.STRONGHOLDS);
    }
    private static boolean done(PlanetProgress progress,PlanetProgress.Stage stage) {
        return progress.stages().get(stage.ordinal()).state()==PlanetProgress.State.DONE;
    }

    /** The spawn search: begun once the stronghold rings are placed, which the spawn chunk would wait on anyway. */
    public static PlanetProgress spawnSearch() {
        var progress=PlanetProgress.current();
        if(progress!=null) {
            progress.begin(PlanetProgress.Stage.SPAWN);
            progress.spawnStep(PlanetProgress.SpawnStep.SEARCHING,"Searching for suitable ground");
        }
        return progress;
    }
    public static void spawnFound(PlanetProgress progress,BlockPos spawn) {
        if(progress==null) return;
        progress.spawn(spawn.getX(),spawn.getZ());
        progress.detail(PlanetProgress.Stage.SPAWN,String.format(java.util.Locale.ROOT,"X %d, Z %d",spawn.getX(),spawn.getZ()));
        progress.finish(PlanetProgress.Stage.SPAWN);
    }

    /** The game's own chunk loading, from the level-load listener every server reports it to: the initial chunks, then
     *  the chunks round the first player, one stage between them. */
    public static final LevelLoadListener LISTENER=new LevelLoadListener() {
        private boolean ours(Stage stage) {return stage==Stage.LOAD_INITIAL_CHUNKS||stage==Stage.LOAD_PLAYER_CHUNKS;}
        @Override public void start(Stage stage,int total) {
            var progress=PlanetProgress.current();
            if(progress!=null&&ours(stage)) progress.progress(PlanetProgress.Stage.SPAWN_CHUNKS,0,total);
        }
        @Override public void update(Stage stage,int done,int total) {
            var progress=PlanetProgress.current();
            if(progress!=null&&ours(stage)) progress.progress(PlanetProgress.Stage.SPAWN_CHUNKS,done,total);
        }
        @Override public void finish(Stage stage) {
            var progress=PlanetProgress.current();
            if(progress!=null&&stage==Stage.LOAD_PLAYER_CHUNKS) progress.finish(PlanetProgress.Stage.SPAWN_CHUNKS);
        }
        @Override public void updateFocus(ResourceKey<Level> dimension,ChunkPos chunk) {}
    };

    /** A dedicated server is ready when it has started: nobody is waiting on a screen. A single-player world is ready when its
     *  player is standing in it, which the client's loading screen says; either is ready when the server stops. */
    static void register() {
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STARTED.register(server->{
            var progress=PlanetProgress.current();
            if(progress!=null&&server.isDedicatedServer()) progress.close();
        });
        net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents.AFTER_RESPAWN.register(
                (oldPlayer,newPlayer,alive)->SpawnChoiceService.ownerChanged(oldPlayer,true));
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT.register(
                (handler,server)->SpawnChoiceService.ownerChanged(handler.player,false));
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPING.register(server->{
            // An unanswered spawn choice dies with the world: nothing is left holding a level that is going away.
            if(!SpawnChoiceService.clear(server)) return;
            var progress=PlanetProgress.current();
            if(progress!=null) progress.close();
        });
    }
}
