package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.realisticworldgen.fabric.SurfaceWeatherThawService.ThermalHistory;
import org.realisticworldgen.fabric.season.SurfaceAir;
import org.realisticworldgen.planet.FrozenFalls;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RiverCurrents;
import org.realisticworldgen.planet.RiverFlowSample;
import org.realisticworldgen.planet.RiverTypes;
import org.realisticworldgen.planet.riverform.RiverType;
import org.realisticworldgen.planet.SeasonalTemperature;
import org.realisticworldgen.planet.season.SeasonCalendar;
import org.realisticworldgen.planet.Year;

import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.DoubleSupplier;
import java.util.function.Function;
import java.util.function.Predicate;

/** Exposed source water freezes from the shore. Vanilla blocks retain their normal physics.
 * A private chunk attachment distinguishes weather ice from player and worldgen ice. */
public final class SeasonalIceService {
    private static final int SAMPLE_TICKS=200,MAX_CACHED_CELLS=128;
    /** 0.012 blocks/tick is about 0.24 blocks/s; only sheltered channel margins can freeze. */
    static final double MAX_ICE_CURRENT_SPEED=.012;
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
        if(chunk==null)return null;
        return surfaceReport(entries(chunk),pos,water->lake
                ||(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator
                &&lakeSurface(generator.model(),water)),chunk::getBlockState);
    }

    // The contained water plane can extend beyond its last basin cell. Only test an
    // exposed source at the resolved height, never a higher channel or a pool underneath.
    static boolean lakeSurface(PlanetModel model,BlockPos water) {
        int x=water.getX(),z=water.getZ(),y=water.getY();
        int id=model.lakeAt(x,z,y-1); // cheap footprint check before sampling the full column
        if(id<0||model.lakes.lakes().get(id).level()!=y)return false;
        var column=model.column(x,z);
        return column.height()<y&&column.water()==y;
    }

    static String surfaceReport(List<WinterIce> records,BlockPos pos,boolean lake,Function<BlockPos,BlockState> read) {
        return surfaceReport(records,pos,ignored->lake,read);
    }

    static String surfaceReport(List<WinterIce> records,BlockPos pos,Predicate<BlockPos> lake,Function<BlockPos,BlockState> read) {
        var state=read.apply(pos);
        var above=state.isAir()||state.is(Blocks.SNOW)||state.getBlock() instanceof SurfaceSnowBlock?state:null;
        if(above!=null) {
            pos=pos.below();
            state=read.apply(pos);
        }
        // Feet can be inside a powder segment, or in air on top with leather boots.
        // Only the selected segment may be partial. Stop at the first gap or obstruction.
        if(above==null||above.isAir()) {
            int limit=(PowderSnowStormPolicy.MAX_TOTAL_LAYERS+7)/8;
            for(int i=0;i<limit&&PowderSnowLayerBlock.isLayer(state);i++) {
                if(above!=null&&PowderSnowLayerBlock.layers(state)!=8)return null;
                above=state;
                pos=pos.below();
                state=read.apply(pos);
            }
        }
        if(state.is(Blocks.WATER)&&state.getFluidState().isSource()
                &&(above!=null?above:read.apply(pos.above())).isAir()&&lake.test(pos))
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

    /** Carry the removed source only while this exact vanilla harvest runs. */
    public record Harvest(ServerLevel level,ServerPlayer player,BlockPos pos) {
        private static final ScopedValue<Harvest> CURRENT=ScopedValue.newInstance();

        public void run(Runnable action) {ScopedValue.where(CURRENT,this).run(action);}

        public static boolean active(ServerLevel level,ServerPlayer player,BlockPos pos) {
            if(!CURRENT.isBound())return false;
            var current=CURRENT.get();
            return current.level==level&&current.player==player&&current.pos.equals(pos);
        }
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

    // Both the saved seasonal_ice block and today's attached ice must wait out skipped weather.
    static boolean iceClockReady(WeatherClockService.Advance clock) {
        return clock.pendingTicks()==0;
    }

    // Two visits during catch-up can spend an entire thaw on the skipped afternoon.
    // Leave the stage and its timestamp intact for the next settled visit.
    static boolean reviewDue(List<WinterIce> records,WeatherClockService.Advance clock) {
        return !records.isEmpty()&&iceClockReady(clock);
    }

    /** Share the loaded-chunk weather sweep. Never schedule block ticks on brittle ice:
     * vanilla uses a pending tick as its footstep cracking cooldown. */
    static boolean review(ServerLevel level,PlanetModel model,LevelChunk chunk,WeatherClockService.Advance clock) {
        var records=entries(chunk);
        if(!reviewDue(records,clock))return false;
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
        RiverTypes.Where margin=null;
        if(current.present()) {
            double speed=routedSpeed(current.speedBlocksPerTick(),SurfaceRiverFlowService.currentScale(level,current.reach()));
            if(!calmEnough(speed))return false;
            // A slow reach can still have a fast chute. Use the same scaled column as the river push.
            int x=pos.getX(),z=pos.getZ();
            var flow=RiverFlow.sample(level,x,pos.getY(),z);
            if(!calmColumn(flow,flow==null&&StandingWater.contains(level,x,z)))return false;
        } else {
            // A waterfall or unsupported current has no horizontal Current record. Do not let its source cells freeze;
            // a standing lake sharing the coarse outlet cell remains eligible.
            var column=model.column(pos.getX(),pos.getZ());
            boolean possibleChannel=Double.isFinite(column.riverWater())&&column.channelDistance()<1
                    &&!(Double.isFinite(column.water())&&column.water()>column.riverWater()+1e-6)
                    &&model.lakes.lake(cell)<0;
            if(Double.isFinite(column.fallingWater()))return false;
            if(possibleChannel) {
                margin=lakeMargin(model,pos,column);
                if(margin==null)return false;
            }
        }
        var clock=WeatherClockService.observe(level);
        var climate=history(level,model,cell,clock);
        if(!canStart(clock,climate.current()-lapse(model,cell,pos)))return false;
        // Match the station used for steam even when the lake masks the current.
        if(margin!=null)return model.riverTypes().at(margin.cell(),margin.t())!=RiverType.GEOTHERMAL;
        return !current.present()||!geothermal(model.riverTypes(),current);
    }

    // The contained lake can reach past its last basin cell. Only its actual
    // surface qualifies. A channel crossing the footprint at another grade
    // also has no Current and must stay protected.
    static RiverTypes.Where lakeMargin(PlanetModel model,BlockPos pos,PlanetModel.Sample column) {
        if(model.config.topology()==PlanetConfig.Topology.CUBE
                ||column.water()!=pos.getY()||column.riverWater()!=column.water())return null;
        int x=pos.getX(),z=pos.getZ();
        int lake=model.lakeAt(x,z,column.height());
        if(lake<0||model.lakes.lakes().get(lake).level()!=column.water())return null;
        var station=RiverTypes.where(model,x,z);
        if(station==null||model.rivers.waterfall(station.cell())!=null||FrozenFalls.of(model).openBrink(x,z))return null;
        return station;
    }

    // A random shore tick can land on a skipped cold night between two warm days.
    // Match reviewDue: only settled weather can change the surface.
    static boolean canStart(WeatherClockService.Advance clock,double temperature) {
        return iceClockReady(clock)&&WinterIce.starts(temperature);
    }

    static boolean geothermal(RiverTypes types,RiverCurrents.Current current) {
        return types.at(current.reach(),current.parameter())==RiverType.GEOTHERMAL;
    }

    static boolean warmEnough(ServerLevel level,PlanetModel model,BlockPos pos) {
        int cell=model.grid.cellAt(pos.getX(),pos.getZ());
        var clock=WeatherClockService.observe(level);
        if(!iceClockReady(clock))return false;
        var climate=history(level,model,cell,clock);
        return WeatherThawExposure.aboveFreezing(climate.current()-lapse(model,cell,pos));
    }

    static boolean settledCold(long boundary,double current,double previous,double before) {
        return boundary>=2*Year.TICKS_A_DAY&&Double.isFinite(current)&&Double.isFinite(previous)
                &&Double.isFinite(before)&&current< -2&&previous< -2&&before< -2;
    }

    static double routedSpeed(double authored,double scale) {return authored*scale;}

    // A registered pond masks its river. Otherwise wait for a prepared column before making ice.
    static boolean calmColumn(RiverFlowSample flow,boolean pond) {
        return flow==null?pond:calmEnough(flow.speed());
    }

    static boolean calmEnough(double speedBlocksPerTick) {
        return Double.isFinite(speedBlocksPerTick)&&speedBlocksPerTick>=0
                &&speedBlocksPerTick<=MAX_ICE_CURRENT_SPEED;
    }

    private static double lapse(PlanetModel model,int cell,BlockPos pos) {
        return ThermometerReading.elevationAboveClimate(model,cell,pos.getY())*PlanetModel.LAPSE_PER_METRE
                *SeasonalTemperature.CELSIUS_PER_MODEL_UNIT;
    }

    private static ThermalHistory history(ServerLevel level,PlanetModel model,int cell,WeatherClockService.Advance clock) {
        return SLICES.computeIfAbsent(level,ignored->new Slice()).sample(model,cell,clock.canonicalProcessedTick(),
                clock.sunOffsetTicks(),AtmosphereService.calendar(level,clock),()->SurfaceAir.frame(level,model,cell,clock).anomalyC());
    }

    /** Only annual air follows the season clock. Daily wind, sunlight and both completed
     * weather days must agree with the snow and thaw sweep, even across a saved rate change. */
    static final class Slice {
        private long sampledTick,sunOffset;
        private SeasonCalendar calendar;
        private final Map<Integer,ThermalHistory> cells=new LinkedHashMap<>(16,.75f,true) {
            @Override protected boolean removeEldestEntry(Map.Entry<Integer,ThermalHistory> entry) {
                return size()>MAX_CACHED_CELLS;
            }
        };

        ThermalHistory sample(PlanetModel model,int cell,long now,long sun,SeasonCalendar dates,DoubleSupplier anomaly) {
            long sampled=now-Math.floorMod(now,SAMPLE_TICKS);
            // Two calendars can agree now but disagree about the previous days.
            if(sampled!=sampledTick||sun!=sunOffset||!dates.equals(calendar)) {
                cells.clear();
                sampledTick=sampled;
                sunOffset=sun;
                calendar=dates;
            }
            var prior=cells.get(cell);
            if(prior!=null)return prior;
            var next=SurfaceWeatherThawService.thermalHistory(model,cell,sampled,sun,anomaly.getAsDouble(),dates);
            cells.put(cell,next);
            return next;
        }
    }
}
