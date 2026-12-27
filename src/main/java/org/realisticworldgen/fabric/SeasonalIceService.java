package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.realisticworldgen.fabric.season.Seasons;
import org.realisticworldgen.fabric.season.SurfaceAir;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RiverCurrents;
import org.realisticworldgen.planet.RiverTypes;
import org.realisticworldgen.planet.riverform.RiverType;
import org.realisticworldgen.planet.SeasonalTemperature;
import org.realisticworldgen.planet.SurfaceMicroclimate;
import org.realisticworldgen.planet.Year;

import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Function;

/** Exposed source water freezes from the shore. Vanilla blocks retain their normal physics.
 * A private chunk attachment distinguishes weather ice from player and worldgen ice. */
public final class SeasonalIceService {
    private static final int SAMPLE_TICKS=200,MAX_CACHED_CELLS=128;
    /** 0.012 blocks/tick is about 0.24 blocks/s; only sheltered channel margins can freeze. */
    static final double MAX_ICE_CURRENT_SPEED=.012;
    private record History(double current,double previous,double before) {}
    private record Slice(long sampledTick,long seasonTick,long sunOffset,Map<Integer,History> cells) {}
    private static AttachmentType<List<WinterIce>> owned;
    private static final int MAX_WRITES=16;
    private static final Map<ServerLevel,Slice> SLICES=new WeakHashMap<>();

    private SeasonalIceService() {}

    static void register() {
        owned=AttachmentRegistry.createPersistent(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"winter_ice"),WinterIce.CODEC);
    }

    static List<WinterIce> entries(LevelChunk chunk) {
        return owned==null?List.of():((AttachmentTarget)chunk).getAttachedOrElse(owned,List.of());
    }

    private static void replace(LevelChunk chunk,BlockPos pos,WinterIce next) {
        var prior=entries(chunk);
        if(prior.isEmpty()&&next==null)return;
        var changes=new ArrayList<>(prior);
        boolean removed=changes.removeIf(entry->entry.at(pos));
        if(next!=null)changes.add(next);
        else if(!removed)return;
        var target=(AttachmentTarget)chunk;
        if(changes.isEmpty())target.removeAttached(owned);
        else target.setAttached(owned,List.copyOf(changes));
        chunk.markUnsaved();
    }

    /** AGE changes from walking are still the same block. Replacements lose ownership immediately. */
    public static void changed(LevelChunk chunk,BlockPos pos,BlockState before,BlockState after) {
        if(before.getBlock()!=after.getBlock()&&(before.is(Blocks.BRITTLE_ICE)||before.is(Blocks.ICE))
                &&chunk.getLevel() instanceof ServerLevel)replace(chunk,pos,null);
    }

    /** One query at the selected block or underfoot. Never infer a block's strength from regional ice depth. */
    public static String surfaceReport(ServerLevel level,BlockPos pos,boolean lake) {
        var chunk=level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
        return chunk==null?null:surfaceReport(entries(chunk),pos,lake,chunk::getBlockState);
    }

    static String surfaceReport(List<WinterIce> records,BlockPos pos,boolean lake,Function<BlockPos,BlockState> read) {
        var state=read.apply(pos);
        var above=state.isAir()||state.is(Blocks.SNOW)?state:null;
        if(above!=null) {
            pos=pos.below();
            state=read.apply(pos);
        }
        if(lake&&state.is(Blocks.WATER)&&state.getFluidState().isSource()
                &&(above!=null?above:read.apply(pos.above())).isAir())
            return "Open water here. Lake ice thickness is a regional estimate.";
        if(!state.is(Blocks.ICE)&&!state.is(Blocks.BRITTLE_ICE))return null;
        for(var entry:records) {
            if(!entry.at(pos))continue;
            if(entry.stage().solid()!=state.is(Blocks.ICE))return null;
            return switch(entry.stage()) {
                case FREEZING -> "Brittle ice forming here. It can crack underfoot.";
                case SOLID -> "Ordinary ice here.";
                case SOFTENING -> "Ordinary ice here is starting to soften.";
                case THAWING -> "Brittle ice thawing here. It can crack underfoot.";
            }+" Lake ice thickness is a regional estimate.";
        }
        return null;
    }

    public static boolean frozenSource(ServerLevel level,BlockPos pos) {
        var chunk=level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
        if(chunk!=null)for(var entry:entries(chunk))
            if(entry.at(pos)&&!entry.stage().solid())return true;
        return false;
    }

    public static boolean freeze(ServerLevel level,BlockPos pos,long now) {
        var chunk=level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
        if(chunk==null||!chunk.getBlockState(pos).is(Blocks.WATER)||!chunk.getFluidState(pos).isSource())return false;
        // One weather surface per column. Never orphan an older source under a new upper pool.
        for(var entry:entries(chunk))if(entry.column()==WinterIce.column(pos))return false;
        var next=new WinterIce(WinterIce.column(pos),pos.getY(),WinterIce.Stage.FREEZING,now);
        return write(level,chunk,pos,next);
    }

    private static boolean write(ServerLevel level,LevelChunk chunk,BlockPos pos,WinterIce next) {
        var block=next==null?Blocks.WATER:next.stage().solid()?Blocks.ICE:Blocks.BRITTLE_ICE;
        // The chunk mutation hook retires the outgoing marker, including for our own writes.
        if(!level.setBlockAndUpdate(pos,block.defaultBlockState())||!chunk.getBlockState(pos).is(block))return false;
        if(next!=null)replace(chunk,pos,next);
        return true;
    }

    /** Share the loaded-chunk weather sweep. Never schedule block ticks on brittle ice:
     * vanilla uses a pending tick as its footstep cracking cooldown. */
    static boolean review(ServerLevel level,PlanetModel model,LevelChunk chunk,WeatherClockService.Advance clock) {
        var records=entries(chunk);
        if(records.isEmpty())return false;
        long now=clock.canonicalProcessedTick();
        int writes=0;
        for(var entry:records) {
            if(writes==MAX_WRITES)return true;
            BlockPos pos=entry.position(chunk.getPos());
            boolean solid=entry.stage().solid();
            if(!chunk.getBlockState(pos).is(solid?Blocks.ICE:Blocks.BRITTLE_ICE)) {
                replace(chunk,pos,null);
                continue;
            }
            int cell=model.grid.cellAt(pos.getX(),pos.getZ());
            var climate=history(level,model,cell,clock);
            double lapse=lapse(model,cell,pos);
            double temperature=climate.current()-lapse;
            if(level.getBrightness(LightLayer.BLOCK,pos)>=10)temperature=Math.max(temperature,1);
            boolean deep=settledCold(now-Math.floorMod(now,Year.TICKS_A_DAY),temperature,
                    climate.previous()-lapse,climate.before()-lapse);
            var next=entry.advance(now,temperature,deep);
            if(next==entry)continue;
            // A neighbour update can have broken (or replaced) another block in this snapshot.
            if(!entries(chunk).contains(entry))continue;
            if(next!=null&&next.stage().solid()==solid)replace(chunk,pos,next);
            else write(level,chunk,pos,next);
            writes++;
        }
        return false;
    }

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
        var climate=history(level,model,cell,WeatherClockService.observe(level));
        if(!WinterIce.starts(climate.current()-lapse(model,cell,pos)))return false;
        // Match the river's winter biome and steam. Reuse the current's reach and
        // station only for a cold, slow channel. Standing lakes have no current.
        return !current.present()||!geothermal(model.riverTypes(),current);
    }

    static boolean geothermal(RiverTypes types,RiverCurrents.Current current) {
        return types.at(current.reach(),current.parameter())==RiverType.GEOTHERMAL;
    }

    static boolean warmEnough(ServerLevel level,PlanetModel model,BlockPos pos) {
        int cell=model.grid.cellAt(pos.getX(),pos.getZ());
        var climate=history(level,model,cell,WeatherClockService.observe(level));
        return WeatherThawExposure.aboveFreezing(climate.current()-lapse(model,cell,pos));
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

    private static History history(ServerLevel level,PlanetModel model,int cell,WeatherClockService.Advance clock) {
        long now=clock.canonicalProcessedTick();
        long sampled=now-Math.floorMod(now,SAMPLE_TICKS);
        var snapshot=Seasons.snapshotOf(level);
        long season=snapshot==null?sampled:snapshot.calendar().seasonTick(sampled);
        // Keep local daylight aligned with the sun even when /season changes the calendar.
        long sunOffset=Math.floorMod(clock.sunOffsetTicks()+sampled-season,Year.TICKS_A_DAY);
        var slice=SLICES.get(level);
        if(slice==null||slice.sampledTick()!=sampled||slice.seasonTick()!=season||slice.sunOffset()!=sunOffset) {
            slice=new Slice(sampled,season,sunOffset,new LinkedHashMap<Integer,History>(16,.75f,true) {
                @Override protected boolean removeEldestEntry(Map.Entry<Integer,History> entry) {
                    return size()>MAX_CACHED_CELLS;
                }
            });
            SLICES.put(level,slice);
        }
        return slice.cells().computeIfAbsent(cell,key->sample(model,key,season,sunOffset,
                SurfaceAir.frame(level,model,key,clock).anomalyC()));
    }

    private static History sample(PlanetModel model,int cell,long sampled,long sunOffset,double anomaly) {
        long boundary=sampled-Math.floorMod(sampled,Year.TICKS_A_DAY);
        double[] p=model.grid.block(model.grid.face(cell),model.grid.x(cell),model.grid.z(cell));
        double current=SurfaceMicroclimate.sampleWithSunOffset(model,p[0],p[1],sampled,sunOffset,0,0).surfaceCelsius();
        double previous=dayMean(model,p,boundary-Year.TICKS_A_DAY);
        double before=dayMean(model,p,boundary-2*Year.TICKS_A_DAY);
        return new History(SurfaceWeatherThawService.siteCelsius(current,anomaly),previous,before);
    }

    private static double dayMean(PlanetModel model,double[] p,long dayStart) {
        return (SurfaceMicroclimate.sample(model,p[0],p[1],dayStart+6_000,0,0).surfaceCelsius()
                +SurfaceMicroclimate.sample(model,p[0],p[1],dayStart+18_000,0,0).surfaceCelsius())*.5;
    }
}
