package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.SurfaceCondensation;
import org.realisticworldgen.planet.SurfaceFrostLifecycle;
import org.realisticworldgen.planet.season.SeasonCalendar;

/** Bounded condensation visuals: dew is particle-only; frost may add one owned air-space skin per sample. */
final class SurfaceDewEffects {
    private SurfaceDewEffects() {}

    static SurfaceCondensation.Sample condensation(PlanetModel model,double x,double z,WeatherClockService.Advance clock,
                                                     SeasonCalendar calendar,double rain,double convective,
                                                     LocalWeatherPackets.Wetness wetness) {
        long tick=clock.processedWeatherTick();
        double water=wetness==null||wetness.source().isEmpty()?0:wetness.storageMm()/wetness.capacityMm();
        return SurfaceCondensation.sampleAtSeason(model,x,z,tick,clock.sunOffsetTicks(),calendar.seasonTick(tick),
                rain,convective,water);
    }

    static void send(ServerLevel level,ServerPlayer player,PlanetModel model,WeatherClockService.Advance clock,
                     double rain,double snow,double convective,LocalWeatherPackets.Wetness wetness) {
        long weatherTick=clock.processedWeatherTick();
        var condensation=condensation(model,player.getX(),player.getZ(),clock,AtmosphereService.calendar(level,clock),
                rain,convective,wetness);
        double precipitation=Math.max(rain,snow);
        int count=visibleDewCount(condensation.dewPotential(),precipitation);
        for(int k=0;k<count;k++) {
            long key=model.seed^weatherTick/LocalWeatherPackets.SEND_TICKS
                    ^player.getUUID().getLeastSignificantBits()^(k*0x9e3779b97f4a7c15L);
            int x=(int)Math.floor(player.getX())+(int)Math.floor(Noise.unit(key)*17)-8;
            int z=(int)Math.floor(player.getZ())+(int)Math.floor(Noise.unit(key^0x632be59bd9b4e019L)*17)-8;
            if(!level.hasChunk(x>>4,z>>4))continue;
            int y=Heights.top(level,Heightmap.Types.MOTION_BLOCKING,x,z);
            var pos=new BlockPos(x,y,z);var surface=level.getBlockState(pos);
            if(!suitable(surface))continue;
            level.sendParticles(ParticleTypes.FALLING_WATER,x+.5,y+1.06,z+.5,1,.08,.02,.08,.005);
        }
        placeFrost(level,player,model,weatherTick,visibleFrostPotential(condensation.frostPotential(),precipitation));
    }

    static int particleCount(double dewPotential) {
        return Math.clamp((int)Math.floor(Noise.clamp(dewPotential,0,1)*3),0,2);
    }
    static int visibleDewCount(double dewPotential,double rainIntensity) {
        return rainIntensity>=.04?0:particleCount(dewPotential);
    }
    /** Active rain or snow owns the visible surface event; frost deposition waits for a clear interval. */
    static double visibleFrostPotential(double frostPotential,double precipitationIntensity) {
        return precipitationIntensity>=.04?0:Noise.clamp(frostPotential,0,1);
    }

    private static boolean suitable(net.minecraft.world.level.block.state.BlockState state) {
        return state.is(BlockTags.LEAVES)||state.is(Blocks.GRASS_BLOCK)||state.is(Blocks.MOSS_BLOCK)
                ||state.is(Blocks.SHORT_GRASS)||state.is(Blocks.FERN);
    }

    /** One attempted air-only placement per sample. The distinct block ID is durable ownership across reloads. */
    private static void placeFrost(ServerLevel level,ServerPlayer player,PlanetModel model,long weatherTick,double frostPotential) {
        long key=model.seed^weatherTick/LocalWeatherPackets.SEND_TICKS^player.getUUID().getMostSignificantBits()^0x46524f53544cL;
        int x=(int)Math.floor(player.getX())+(int)Math.floor(Noise.unit(key)*17)-8;
        int z=(int)Math.floor(player.getZ())+(int)Math.floor(Noise.unit(key^0x85157af5d66d8415L)*17)-8;
        boolean loaded=level.hasChunk(x>>4,z>>4);
        if(!loaded||SurfaceFrostLifecycle.decide(false,frostPotential)!=SurfaceFrostLifecycle.Action.GROW)return;
        int y=Heights.free(level,Heightmap.Types.MOTION_BLOCKING,x,z);
        var pos=new BlockPos(x,y,z);var existing=level.getBlockState(pos);
        var support=level.getBlockState(pos.below());
        boolean supported=suitable(support)&&support.isFaceSturdy(level,pos.below(),Direction.UP);
        if(!SurfaceFrostLifecycle.mayPlace(true,existing.isAir(),supported,frostPotential))return;
        var frost=WorldgenContent.SURFACE_FROST.defaultBlockState()
                .setValue(MultifaceBlock.getFaceProperty(Direction.DOWN),true);
        level.setBlock(pos,frost,3);
    }
}
