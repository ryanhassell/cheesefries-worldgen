package org.realisticworldgen.client;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.fabric.AtmosphereWeatherAdapter;
import org.realisticworldgen.fabric.Heights;
import org.realisticworldgen.fabric.WorldgenContent;
import org.realisticworldgen.planet.WeatherEventState;
import org.realisticworldgen.planet.atmosphere.WeatherSample;
import org.realisticworldgen.planet.atmosphere.AtmosphereNow;

/** Tests the local reach of a regional airborne sediment signal. */
final class DustWallClimate {
    private DustWallClimate() {}

    static double exposure(double eye,double ground,int sea,boolean open,boolean frozen,
                           double airC,double skinC,double rain,double snow) {
        if(!open||frozen||!Double.isFinite(eye+ground+airC+skinC+rain+snow)) return 0;
        double warmth=1-AirBudget.fade(Math.min(airC,skinC),0,5);
        double dry=AirBudget.fade(Math.max(rain,snow),.005,AtmosphereWeatherAdapter.PHASE_MIN);
        // A warm, high desert can carry dust. Taper cool ridges with relief above local sea level.
        double alpine=(1-AirBudget.fade(ground-sea,64,144))*AirBudget.fade(airC,5,14);
        return warmth*dry*(1-alpine)*AirBudget.fade(eye-ground,110,130);
    }

    static boolean covered(AtmosphereNow now,double x,double z) {
        return now.staleFactor()>0&&CameraRain.covered(now,x,z);
    }

    static double target(double event,double transport,double distance,double exposure) {
        double tail=AirBudget.fade(-distance,DustWallLook.DEPTH,1.5*DustWallLook.DEPTH);
        return Math.max(event,transport)*tail*exposure;
    }

    static double approach(double previous,double target) {
        return previous+Math.clamp(target-previous,-.08,.04);
    }

    private static boolean frozen(BlockState s) {
        return s.is(BlockTags.SNOW)||s.is(BlockTags.ICE)||s.is(WorldgenContent.SURFACE_SNOW)||s.is(WorldgenContent.SURFACE_FROST)
                ||s.is(WorldgenContent.SNOWLOGGED_VEGETATION)||s.is(WorldgenContent.POWDER_SNOW_LAYER)
                ||s.is(WorldgenContent.ICE_SHEET)||s.is(WorldgenContent.SEASONAL_ICE)||s.is(WorldgenContent.DIRTY_ICE);
    }

    /** At most one weather probe per tick, with the render camera's actual Y and its loaded ground. */
    static double at(ClientLevel level,double x,double y,double z,WeatherEventState event,WeatherSample sample) {
        var eye=BlockPos.containing(x,y,z);
        int bx=eye.getX(),bz=eye.getZ();
        var chunk=level.getChunkSource().getChunk(bx>>4,bz>>4,ChunkStatus.FULL,false);
        if(chunk==null) return 0;
        int ground=Heights.free(chunk,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,bx,bz);
        if(ground<=level.getMinY()+2) return 0;
        boolean open=Heights.free(chunk,Heightmap.Types.MOTION_BLOCKING,bx,bz)<=eye.getY()+1;
        var foot=new BlockPos(bx,ground,bz);
        var surface=chunk.getBlockState(foot.below());
        boolean frost=frozen(surface)||frozen(chunk.getBlockState(foot));
        if(!open||frost||!surface.getFluidState().isEmpty()) return 0;
        if(event!=null&&switch(event.kind()) {
            case BLIZZARD,THUNDERSNOW,SNOW,FREEZING_RAIN,HAIL -> true;
            default -> false;
        }) return 0;
        int sea=level.getSeaLevel();
        if(AtmosphereFacade.active(level)) {
            var now=AtmosphereFacade.now();
            if(!covered(now,x,z)) return 0;
            var local=AtmosphereView.sampleAt(x,y,z,ground,0,sample);
            return exposure(y,ground,sea,open,frost,local.airC,local.surfaceC,local.rainIntensity,local.snowIntensity);
        }
        // The vanilla fallback uses the altitude-adjusted snow line.
        boolean cold=chunk.getBiome(bx,eye.getY(),bz).value().coldEnoughToSnow(eye,sea);
        return cold?0:AirBudget.fade(LocalWeatherView.vanillaRainLevel(level),.005,.05)*AirBudget.fade(y-ground,110,130);
    }
}
