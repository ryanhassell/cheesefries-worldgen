package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RiverCurrents;
import org.realisticworldgen.planet.SeasonalTemperature;
import org.realisticworldgen.planet.SurfaceMicroclimate;
import org.realisticworldgen.planet.Year;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;

/** Seasonal freeze/thaw gate for exposed source water. Fast channels retain their water and vanilla ice is never
 *  claimed. Repeated queries reuse a small climate-cell cache rather than resampling the whole microclimate per block. */
public final class SeasonalIceService {
    private static final int SAMPLE_TICKS=200,MAX_CACHED_CELLS=128;
    /** 0.012 blocks/tick is about 0.24 blocks/s; only sheltered channel margins can freeze. */
    static final double MAX_ICE_CURRENT_SPEED=.012;
    private record History(double current,double previous,double before) {}
    private record Slice(long sampledTick,long sunOffset,Map<Integer,History> cells) {}
    private static final Map<ServerLevel,Slice> SLICES=new WeakHashMap<>();

    private SeasonalIceService() {}

    public static boolean shouldFreeze(ServerLevel level,PlanetModel model,BlockPos pos) {
        if(!level.getBlockState(pos).is(Blocks.WATER)||!level.getFluidState(pos).isSource()
                ||level.getBrightness(LightLayer.BLOCK,pos)>=10)return false;
        int cell=model.grid.cellAt(pos.getX(),pos.getZ());
        BlockPos[] adjacent={pos.west(),pos.east(),pos.north(),pos.south()};
        boolean edge=false;
        for(var side:adjacent) {
            if(!level.hasChunk(side.getX()>>4,side.getZ()>>4))return false;
            if(!level.isWaterAt(side))edge=true;
        }
        if(!edge)return false;
        var current=RiverCurrents.of(model).at(pos.getX(),pos.getY(),pos.getZ());
        if(current.present()) {
            double speed=routedSpeed(current.speedBlocksPerTick(),SurfaceRiverFlowService.currentScale(level,current.reach()));
            if(!calmEnough(speed))return false;
        } else {
            // A waterfall or unsupported current has no horizontal Current record. Do not let its source cells freeze;
            // a standing lake sharing the coarse outlet cell remains eligible.
            var column=model.column(pos.getX(),pos.getZ());
            boolean channelOwnsSurface=Double.isFinite(column.riverWater())&&column.channelDistance()<1
                    &&!(Double.isFinite(column.water())&&column.water()>column.riverWater()+1e-6)
                    &&model.lakes.lake(cell)<0;
            if(Double.isFinite(column.fallingWater())||channelOwnsSurface)return false;
        }
        var clock=WeatherClockService.observe(level);long now=clock.canonicalProcessedTick();
        long boundary=now-Math.floorMod(now,Year.TICKS_A_DAY);
        if(boundary<2*Year.TICKS_A_DAY)return false;
        var climate=history(level,model,cell,now,clock.sunOffsetTicks());
        double lapse=lapse(model,cell,pos);
        return settledCold(boundary,climate.current()-lapse,climate.previous()-lapse,climate.before()-lapse);
    }

    static boolean warmEnough(ServerLevel level,PlanetModel model,BlockPos pos) {
        var clock=WeatherClockService.observe(level);long now=clock.canonicalProcessedTick();
        long boundary=now-Math.floorMod(now,Year.TICKS_A_DAY);
        if(boundary<2*Year.TICKS_A_DAY)return false;
        int cell=model.grid.cellAt(pos.getX(),pos.getZ());
        var climate=history(level,model,cell,now,clock.sunOffsetTicks());double lapse=lapse(model,cell,pos);
        return SurfaceWeatherThawService.settledWarmth(boundary,climate.current()-lapse,
                climate.previous()-lapse,climate.before()-lapse);
    }

    static boolean settledCold(long boundary,double current,double previous,double before) {
        return boundary>=2*Year.TICKS_A_DAY&&Double.isFinite(current)&&Double.isFinite(previous)
                &&Double.isFinite(before)&&current< -2&&previous< -2&&before< -2;
    }

    static double routedSpeed(double authored,double scale) {return authored*scale;}

    static boolean calmEnough(double speedBlocksPerTick) {
        return Double.isFinite(speedBlocksPerTick)&&speedBlocksPerTick>=0
                &&speedBlocksPerTick<=MAX_ICE_CURRENT_SPEED;
    }

    private static double lapse(PlanetModel model,int cell,BlockPos pos) {
        return ThermometerReading.elevationAboveClimate(model,cell,pos.getY())*PlanetModel.LAPSE_PER_METRE
                *SeasonalTemperature.CELSIUS_PER_MODEL_UNIT;
    }

    private static History history(ServerLevel level,PlanetModel model,int cell,long now,long sunOffset) {
        long sampled=now-Math.floorMod(now,SAMPLE_TICKS);
        var slice=SLICES.get(level);
        if(slice==null||slice.sampledTick()!=sampled||slice.sunOffset()!=sunOffset) {
            slice=new Slice(sampled,sunOffset,new LinkedHashMap<Integer,History>(16,.75f,true) {
                @Override protected boolean removeEldestEntry(Map.Entry<Integer,History> entry) {
                    return size()>MAX_CACHED_CELLS;
                }
            });
            SLICES.put(level,slice);
        }
        return slice.cells().computeIfAbsent(cell,key->sample(model,key,sampled,sunOffset));
    }

    private static History sample(PlanetModel model,int cell,long sampled,long sunOffset) {
        long boundary=sampled-Math.floorMod(sampled,Year.TICKS_A_DAY);
        double[] p=model.grid.block(model.grid.face(cell),model.grid.x(cell),model.grid.z(cell));
        double current=SurfaceMicroclimate.sampleWithSunOffset(model,p[0],p[1],sampled,sunOffset,0,0).surfaceCelsius();
        double previous=dayMean(model,p,boundary-Year.TICKS_A_DAY);
        double before=dayMean(model,p,boundary-2*Year.TICKS_A_DAY);
        return new History(current,previous,before);
    }

    private static double dayMean(PlanetModel model,double[] p,long dayStart) {
        return (SurfaceMicroclimate.sample(model,p[0],p[1],dayStart+6_000,0,0).surfaceCelsius()
                +SurfaceMicroclimate.sample(model,p[0],p[1],dayStart+18_000,0,0).surfaceCelsius())*.5;
    }
}
