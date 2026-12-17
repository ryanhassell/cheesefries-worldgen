package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.realisticworldgen.planet.*;
import java.util.*;

/** Bounded live owner: canonical generated-sand tiles -> durable transport -> positive-airborne client cues. */
public final class AeolianDustLiveService {
    public static final int INTERVAL_TICKS=SurfaceWetnessLiveService.INTERVAL_TICKS,MAX_NEW_TILES=2,TILE_SIDE=3;
    static final String SOURCE_PREFIX="model2-";
    record Tile(long id,int anchor,List<Long> cells) {}
    private record Cue(long gameTick,double intensity) {}
    private static final Map<ServerLevel,Map<Long,Cue>> CUES=new WeakHashMap<>();
    private AeolianDustLiveService() {}
    public static void register() {
        AeolianDustPackets.register();
        ServerTickEvents.END_LEVEL_TICK.register(level->WeatherTickGuard.run(level,"AeolianDustLiveService",level.getGameTime(),()->{
            if(level.getGameTime()%INTERVAL_TICKS==157&&!level.players().isEmpty())tick(level);
        }));
    }
    static void tick(ServerLevel level) {
        if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))return;
        var wetnessData=SurfaceWetnessLiveService.active(level);if(wetnessData==null||!wetnessData.initialized())return;
        var model=generator.model();var dustData=level.getDataStorage().computeIfAbsent(AeolianDustSavedData.TYPE);
        var recipients=new LinkedHashMap<Long,List<ServerPlayer>>();var plans=new LinkedHashMap<Long,Tile>();
        for(var player:level.players()) {
            var tile=tile(model,model.grid.cellAt(player.getX(),player.getZ()));if(tile==null)continue;
            plans.putIfAbsent(tile.id(),tile);
            recipients.computeIfAbsent(tile.id(),ignored->new ArrayList<>()).add(player);
        }
        int admitted=0;
        for(var entry:plans.entrySet()) {
            var tile=entry.getValue();var selection=selection(tile);var wetnessAuthority=new SurfaceWetnessAeolianAdapter.Authority(wetnessData.snapshot().sourceId(),selection.identity(),INTERVAL_TICKS);
            var first=wetnessData.snapshot().cells().get(tile.cells().getFirst());if(first==null)continue;
            long boundaryTick=SurfaceWetnessLiveService.tickAtSecond(first.endSecond());if(boundaryTick<INTERVAL_TICKS||boundaryTick%INTERVAL_TICKS!=0)continue;long wetnessStep=boundaryTick/INTERVAL_TICKS;
            try {
                dustData.retireEmptyLegacy(tile.id(),SOURCE_PREFIX);
                var state=dustData.state(tile.id());
                if(state==null) {
                    if(admitted++>=MAX_NEW_TILES)continue;
                    double cellArea=model.grid.config.cellWidth()*model.grid.config.cellWidth();
                    var supply=new AeolianSurfaceSupply.Authority(SOURCE_PREFIX+Long.toUnsignedString(model.fingerprint(),16)+"-tile-"+tile.anchor(),wetnessStep-1,cellArea,1600);
                    var capture=AeolianSurfaceSupply.capture(wetnessData,selection,wetnessAuthority,supply,surfaces(level,model,tile));
                    dustData.track(tile.id(),capture.state());state=capture.state();
                }
                dustData.alignDormantCursor(tile.id(),wetnessStep);state=dustData.state(tile.id());
                var forcing=SurfaceWetnessAeolianAdapter.project(wetnessData,state,selection,wetnessAuthority);
                var at=cellBlock(model,tile.anchor());
                // G13: the wind is the atmosphere's (natural plus a commanded perturbation), so a commanded haboob raises dust.
                var sampled=AtmosphereWeatherAdapter.at(level,model,WeatherClockService.observe(level),at[0],at[1]);
                double[] wind=windVector(sampled.windXMps(),sampled.windZMps());double wx=wind[0],wz=wind[1];double[] unit={wind[2],wind[3]};
                var result=dustData.advance(tile.id(),AeolianTransport.Policy.bounded(),forcing,wx,wz);
                if(result.active()) {
                    var cues=CUES.computeIfAbsent(level,ignored->new LinkedHashMap<>());
                    cues.values().removeIf(cue->level.getGameTime()-cue.gameTick()>AeolianDustPackets.FRESH_TICKS);
                    if(cues.size()>=128&&!cues.containsKey(tile.id()))cues.remove(cues.keySet().iterator().next());
                    cues.put(tile.id(),new Cue(level.getGameTime(),Math.clamp(Math.sqrt(result.airborneKg()/100),.15,1)));
                    send(level,recipients.get(tile.id()),at,unit,result);
                }
            } catch(IllegalArgumentException invalid) {/* incomplete or mixed wetness stencil: withhold this interval */}
        }
    }
    /** The wind {@code {x, z, unitX, unitZ}} of a sample's m/s components; the unit points east when the air is calm. */
    static double[] windVector(double windX,double windZ) {
        double speed=Math.hypot(windX,windZ);
        return speed>1e-9?new double[]{windX,windZ,windX/speed,windZ/speed}:new double[]{0,0,1,0};
    }
    static double intensity(ServerLevel level,PlanetModel model,int cell) {
        var tile=tile(model,cell);var cues=CUES.get(level);if(tile==null||cues==null)return 0;
        var cue=cues.get(tile.id());long now=level.getGameTime();
        return cue!=null&&now>=cue.gameTick()&&now-cue.gameTick()<=AeolianDustPackets.FRESH_TICKS?cue.intensity():0;
    }
    private static void send(ServerLevel level,List<ServerPlayer> players,double[] at,double[] wind,AeolianDustBridge.Result result) {
        var packet=new AeolianDustPackets.State(level.dimension().identifier().toString(),level.getGameTime(),at[0],at[1],
                (float)wind[0],(float)wind[1],(float)result.entrainedKg(),(float)result.airborneKg());
        for(var player:players)if(ServerPlayNetworking.canSend(player,AeolianDustPackets.State.TYPE))ServerPlayNetworking.send(player,packet);
    }
    /** Nonoverlapping face-local 3x3 ownership. Partial edge tiles are withheld, avoiding clamp duplicates and cube seams. */
    static Tile tile(PlanetModel model,int cell) {
        int face=model.grid.face(cell),ox=Math.floorDiv(model.grid.x(cell),TILE_SIDE)*TILE_SIDE;
        int oz=Math.floorDiv(model.grid.z(cell),TILE_SIDE)*TILE_SIDE;
        if(ox+TILE_SIDE>model.grid.n||oz+TILE_SIDE>model.grid.n)return null;
        var cells=new ArrayList<Long>(9);
        for(int z=0;z<TILE_SIDE;z++)for(int x=0;x<TILE_SIDE;x++) {
            int at=model.grid.index(face,ox+x,oz+z);if(model.grid.face(at)!=face)return null;cells.add((long)at);
        }
        if(new HashSet<>(cells).size()!=9)return null;
        int anchor=Math.toIntExact(cells.getFirst());return new Tile(anchor+1L,anchor,List.copyOf(cells));
    }
    static List<Long> stencilCells(PlanetModel model,int center){var tile=tile(model,center);return tile==null?List.of():tile.cells();}
    static SurfaceWetnessAeolianAdapter.Selection selection(Tile tile){return new SurfaceWetnessAeolianAdapter.Selection(3,3,tile.cells(),Collections.nCopies(9,SurfaceWetnessLiveService.STORAGE_CAPACITY_MM));}
    static List<AeolianSurfaceSupply.Surface> surfaces(PlanetModel model,Tile tile) {return surfaces(null,model,tile);}
    /** A cell's loose material: the wind's sand where the model has laid some, else the desert surface itself (sand, pavement,
     *  terracotta by block or biome), which the sand field reads as zero over most real deserts. */
    static List<AeolianSurfaceSupply.Surface> surfaces(ServerLevel level,PlanetModel model,Tile tile) {
        var out=new ArrayList<AeolianSurfaceSupply.Surface>(9);
        for(long id:tile.cells()) {
            var p=cellBlock(model,Math.toIntExact(id));int x=(int)Math.round(p[0]),z=(int)Math.round(p[1]);
            var sample=model.column(x,z);
            boolean exposed=sample.height()>=sample.water()
                    &&Surfaces.classify(model,sample,x,z,0,0,0)==Surfaces.Kind.SAND;
            if(exposed||sample.sand()>0||Surfaces.sandDepth(sample)>0) {
                out.add(new AeolianSurfaceSupply.Surface(id,sample.sand(),Surfaces.sandDepth(sample),exposed,1));
            } else if(level!=null?SandSupply.levelSupplies(level,model,x,z):SandSupply.modelSupplies(model,sample,x,z)) {
                // No modeled sand body, but the ground is a desert surface: a thin mobile veneer, less erodible than dune sand.
                out.add(new AeolianSurfaceSupply.Surface(id,AeolianSurfaceSupply.MOBILE_DEPTH_METERS,1,true,SandSupply.erodibility(false)));
            } else out.add(new AeolianSurfaceSupply.Surface(id,sample.sand(),0,false,1));
        }
        return List.copyOf(out);
    }
    private static double[] cellBlock(PlanetModel model,int cell){return model.grid.block(model.grid.face(cell),model.grid.x(cell),model.grid.z(cell));}
}
