package org.realisticworldgen.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.LightLayer;
import org.realisticworldgen.fabric.BlueGrottoPackets;
import org.realisticworldgen.planet.BlueGrottos;
import org.realisticworldgen.planet.BlueGrottoOptics;

/** Live daylight transmitted through an actual loaded submerged Blue Grotto aperture. */
public final class BlueGrottoLight {
    private BlueGrottoLight() {}
    private static ClientLevel world;
    private static BlueGrottoPackets.State state;
    private static long heard;
    private static double strength;
    private static final BlockPos.MutableBlockPos POS=new BlockPos.MutableBlockPos();

    public static void receive(BlueGrottoPackets.State packet,ClientLevel level) {
        if(!packet.dimension().equals(level.dimension().identifier().toString()))return;
        if(world!=level)forget();world=level;state=packet;heard=level.getGameTime();
    }

    /** Called once from WaterLight while its Air.State and live weather are current. */
    public static void tick(Air.State air) {
        strength=0;
        if(world!=air.level){forget();world=air.level;return;}
        if(state==null||air.time-heard>80||!air.underwater||!air.sunUp)return;
        int x=(int)Math.floor(air.x),y=(int)Math.floor(air.y),z=(int)Math.floor(air.z);
        if(!air.level.getFluidState(POS.set(x,y,z)).is(FluidTags.WATER))return;
        for(var grotto:state.grottos()) {
            if(!validAperture(air.level,grotto))continue;
            double transmission=nearTransmission(grotto,x,y,z);if(transmission<=0)continue;
            int sky=air.level.getBrightness(LightLayer.SKY,POS.set(grotto.oceanX(),grotto.surfaceY()+1,grotto.oceanZ()));
            double live=BlueGrottos.daylight(transmission,sky,air.sunUp,air.night,air.rain,air.thunder);
            strength=Math.max(strength,live);
        }
    }

    private static boolean validAperture(ClientLevel level,BlueGrottoPackets.Grotto grotto) {
        if(!level.hasChunk(grotto.portalX()>>4,grotto.portalZ()>>4)
                ||!level.hasChunk(grotto.oceanX()>>4,grotto.oceanZ()>>4))return false;
        var feet=level.getFluidState(POS.set(grotto.portalX(),grotto.portalY(),grotto.portalZ()));
        var head=level.getFluidState(POS.set(grotto.portalX(),grotto.portalY()+1,grotto.portalZ()));
        if(!feet.is(FluidTags.WATER)||!feet.isSource()||!head.is(FluidTags.WATER)||!head.isSource())return false;
        for(int y=grotto.portalY();y<=grotto.surfaceY();y++) {
            var water=level.getFluidState(POS.set(grotto.oceanX(),y,grotto.oceanZ()));
            if(!water.is(FluidTags.WATER)||!water.isSource())return false;
        }
        return level.getBlockState(POS.set(grotto.oceanX(),grotto.surfaceY()+1,grotto.oceanZ())).isAir()
                &&level.canSeeSky(POS);
    }

    private static double nearTransmission(BlueGrottoPackets.Grotto grotto,int x,int y,int z) {
        return BlueGrottoOptics.transmission(grotto.samples(),grotto.portalX(),grotto.portalY(),grotto.portalZ(),
                x,y,z,(wx,wy,wz)->liveWater(world,wx,wy,wz));
    }

    private static boolean liveWater(ClientLevel level,int x,int y,int z) {
        if(!level.hasChunk(x>>4,z>>4))return false;
        var feet=level.getFluidState(POS.set(x,y,z));var head=level.getFluidState(POS.set(x,y+1,z));
        return feet.is(FluidTags.WATER)&&feet.isSource()&&head.is(FluidTags.WATER)&&head.isSource();
    }

    /** Blue optical share for WaterLight/AirSky; zero unless current loaded water and live aperture daylight agree. */
    public static double strength(){return strength;}
    public static float tint(int channel){return switch(channel){case 0->.06F;case 1->.34F;default->.86F;};}
    public static void forget(){world=null;state=null;heard=0;strength=0;}
}
