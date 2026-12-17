package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.Winds;

/**
 * The surface climate channel: what the atmosphere does not send. Latitude, a regional moisture proxy and the persisted
 * surface and root-zone water of the player's cell, once every {@link #SEND_TICKS} ticks while the atmosphere serves the level.
 * The sky, the rain, the wind and the events travel on the atmosphere's own packets and on {@code weather_event_v1}.
 */
public final class LocalWeatherPackets {
    public static final int SEND_TICKS=40;
    private LocalWeatherPackets() {}

    public record State(String dimension,long weatherTick,float regionalMoisture,float latitude,
                        String wetnessSource,long wetnessCell,long wetnessEndSecond,float wetnessMm,float wetnessCapacityMm,
                        float soilWaterMm,float soilCapacityMm)
            implements CustomPacketPayload {
        public static final Type<State> TYPE=new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"surface_climate_v1"));
        /** A packet with no persisted wetness observation (the cell is unloaded, untracked or stale). */
        public State(String dimension,long weatherTick,float regionalMoisture,float latitude) {
            this(dimension,weatherTick,regionalMoisture,latitude,"",-1,0,0,0,0,0);
        }
        public static final StreamCodec<RegistryFriendlyByteBuf,State> CODEC=StreamCodec.of((b,p)->{
            b.writeUtf(p.dimension,128);b.writeVarLong(p.weatherTick);b.writeFloat(p.regionalMoisture);b.writeFloat(p.latitude);
            b.writeUtf(p.wetnessSource,SurfaceWetnessSavedData.MAX_SOURCE_LENGTH);b.writeVarLong(p.wetnessCell);
            b.writeVarLong(p.wetnessEndSecond);b.writeFloat(p.wetnessMm);b.writeFloat(p.wetnessCapacityMm);
            b.writeFloat(p.soilWaterMm);b.writeFloat(p.soilCapacityMm);
        },b->{
            var state=new State(b.readUtf(128),b.readVarLong(),b.readFloat(),b.readFloat(),
                b.readUtf(SurfaceWetnessSavedData.MAX_SOURCE_LENGTH),b.readVarLong(),b.readVarLong(),b.readFloat(),b.readFloat(),
                b.readFloat(),b.readFloat());
            if(state.dimension.isBlank()||state.weatherTick<0||!unit(state.regionalMoisture)
                    ||!Float.isFinite(state.latitude)||Math.abs(state.latitude)>1||!validWetness(state))
                throw new IllegalArgumentException("Invalid surface climate state");
            return state;
        });
        @Override public Type<State> type(){return TYPE;}
    }

    public static void register() {
        PayloadTypeRegistry.clientboundPlay().register(State.TYPE,State.CODEC);
        WeatherEventPackets.register();
        ServerTickEvents.END_LEVEL_TICK.register(level->WeatherTickGuard.run(level,"LocalWeatherPackets",level.getGameTime(),()->{
            if(level.getGameTime()%SEND_TICKS!=17||level.players().isEmpty()
                    ||!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))return;
            var clock=WeatherClockService.observe(level);var model=generator.model();
            // Only a level the atmosphere serves has a sample to send; a failed, off or cube level sends nothing.
            if(!AtmosphereWeatherAdapter.active(level))return;
            String dimension=level.dimension().identifier().toString();
            for(var player:level.players()) {
                int cell=model.grid.cellAt(player.getX(),player.getZ());
                var sample=RegionalWeatherService.atFor(player,level,model,clock,null,player.getX(),player.getZ());
                if(ServerPlayNetworking.canSend(player,State.TYPE)) {
                    double rain=sample.rain(),snow=sample.snow(),convective=sample.convective();
                    var wetnessData=SurfaceWetnessLiveService.active(level);
                    var wetness=observeWetness(wetnessData,cell,
                        level.hasChunk(player.getBlockX()>>4,player.getBlockZ()>>4),clock.canonicalProcessedTick(),
                        SurfaceWetnessLiveService.expectedSourceId(level,wetnessData,clock,null));
                    SurfaceDewEffects.send(level,player,model,clock.processedWeatherTick(),clock.sunOffsetTicks(),
                        rain,snow,convective,wetness);
                    ServerPlayNetworking.send(player,new State(dimension,clock.processedWeatherTick(),
                        (float)Noise.clamp(model.moisture(cell),0,1),(float)model.grid.latitude(cell),
                        wetness.source(),wetness.cell(),wetness.endSecond(),wetness.storageMm(),wetness.capacityMm(),
                        wetness.soilWaterMm(),wetness.soilCapacityMm()));
                    if(ServerPlayNetworking.canSend(player,WeatherEventPackets.State.TYPE))
                        ServerPlayNetworking.send(player,new WeatherEventPackets.State(dimension,clock.processedWeatherTick(),sample.event(),sample.eventCommanded()));
                }
            }
        }));
    }

    /** Smooth intensity proxy: drizzle remains faint; 2.5 mm/hour is visibly steady rain. */
    static double rainVisibility(double liquidMmPerHour){return Noise.clamp(1-Math.exp(-Math.max(0,liquidMmPerHour)/2.5),0,1);}
    static double windBlocksPerTick(double metresPerSecond) {return Noise.clamp(Math.max(0,metresPerSecond)/333,0,.1);}
    /**
     * Downwind in Minecraft X/Z. The heading is face-local, so its small step is mapped through PlanetGrid.block instead
     * of assuming the face axes are the block axes. At an outline seam the entity and its yaw are rotated by CubeAtlas;
     * the next packet is expressed through the destination face's mapped basis.
     */
    static double[] windUnit(org.realisticworldgen.planet.PlanetModel model,double blockX,double blockZ) {
        var face=model.grid.facePoint(blockX,blockZ);
        return windUnit(model,blockX,blockZ,Winds.heading(model,face.face(),face.u(),face.v()));
    }
    static double[] windUnit(org.realisticworldgen.planet.PlanetModel model,double blockX,double blockZ,double heading) {
        var face=model.grid.facePoint(blockX,blockZ);
        double gx=(face.u()+1)*model.grid.n*.5-.5,gz=(face.v()+1)*model.grid.n*.5-.5;
        double[] at=model.grid.block(face.face(),gx,gz);
        double step=.25;
        double[] toward=model.grid.block(face.face(),gx+Math.cos(heading)*step,gz+Math.sin(heading)*step);
        double dx=toward[0]-at[0],dz=toward[1]-at[1],length=Math.hypot(dx,dz);
        return length<1e-9?new double[]{1,0}:new double[]{dx/length,dz/length};
    }
    private static boolean unit(float value){return Float.isFinite(value)&&value>=0&&value<=1;}
    record Wetness(String source,long cell,long endSecond,float storageMm,float capacityMm,
                   float soilWaterMm,float soilCapacityMm) {}
    static Wetness observeWetness(SurfaceWetnessSavedData data,long cell,boolean loaded,long canonicalTick,String expectedSource) {
        if(!loaded||data==null||!data.initialized()||canonicalTick<0||expectedSource==null
                ||!data.snapshot().sourceId().equals(expectedSource))return absentWetness();
        var state=data.snapshot().cells().get(cell);if(state==null||state.storageMm()>SurfaceWetnessLiveService.STORAGE_CAPACITY_MM)return absentWetness();
        long boundary=canonicalTick-Math.floorMod(canonicalTick,SurfaceWetnessLiveService.INTERVAL_TICKS);
        long current=SurfaceWetnessLiveService.secondAtTick(boundary);
        long previous=boundary>=SurfaceWetnessLiveService.INTERVAL_TICKS
            ?SurfaceWetnessLiveService.secondAtTick(boundary-SurfaceWetnessLiveService.INTERVAL_TICKS):current;
        // One interval permits packet/service callback ordering at a boundary; older catch-up state is never rendered.
        if(state.endSecond()!=current&&state.endSecond()!=previous)return absentWetness();
        float soilMm=0,soilCapacityMm=0;
        var combined=data.combinedSnapshot().orElse(null);
        if(combined!=null&&combined.soilPolicyId()==SurfaceWetnessLiveService.SOIL_POLICY.id()) {
            var root=combined.cell(cell);
            if(root!=null&&root.endSecond()==state.endSecond()
                    &&root.soilStorageMm()<=SurfaceWetnessLiveService.SOIL_POLICY.capacityMm()) {
                soilMm=(float)root.soilStorageMm();
                soilCapacityMm=(float)SurfaceWetnessLiveService.SOIL_POLICY.capacityMm();
            }
        }
        return new Wetness(data.snapshot().sourceId(),cell,state.endSecond(),(float)state.storageMm(),
            (float)SurfaceWetnessLiveService.STORAGE_CAPACITY_MM,soilMm,soilCapacityMm);
    }
    private static Wetness absentWetness(){return new Wetness("",-1,0,0,0,0,0);}
    private static boolean validWetness(State state) {
        if(state.wetnessSource.isEmpty())return state.wetnessCell==-1&&state.wetnessEndSecond==0&&state.wetnessMm==0
            &&state.wetnessCapacityMm==0&&state.soilWaterMm==0&&state.soilCapacityMm==0;
        return !state.wetnessSource.isBlank()&&state.wetnessCell>=0&&state.wetnessEndSecond>=0
            &&Float.isFinite(state.wetnessMm)&&state.wetnessMm>=0&&Float.isFinite(state.wetnessCapacityMm)
            &&state.wetnessCapacityMm>0&&state.wetnessMm<=state.wetnessCapacityMm
            &&Float.isFinite(state.soilWaterMm)&&state.soilWaterMm>=0
            &&Float.isFinite(state.soilCapacityMm)&&state.soilCapacityMm>=0
            &&((state.soilCapacityMm==0&&state.soilWaterMm==0)
                ||(state.soilCapacityMm>0&&state.soilWaterMm<=state.soilCapacityMm));
    }
}
