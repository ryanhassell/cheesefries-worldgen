package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Small loaded-only shelter probes. A roof stops precipitation; an upwind wall also reduces wind force. */
final class WeatherShelter {
    static final double WIND_REACH=8;
    record Exposure(double precipitation,double wind) {
        static final Exposure SHELTERED=new Exposure(0,0);
    }
    interface Access {
        boolean loaded(int chunkX,int chunkZ);
        boolean skyOpen(BlockPos eye);
        boolean clear(Vec3 from,Vec3 to);
    }
    private WeatherShelter() {}

    static Exposure sample(ServerLevel level,ServerPlayer player,RegionalWeatherService.Sample weather) {
        return sample(player.getEyePosition(),player.getY()+.6,weather.windXMps(),weather.windZMps(),
                player.isUnderWater()||player.isInLava(),new Access() {
                    @Override public boolean loaded(int x,int z){return level.hasChunk(x,z);}
                    // Same test as the client's Air.skyOpen: glass and other motion-blocking roofs shelter.
                    @Override public boolean skyOpen(BlockPos pos){
                        return Heights.free(level,Heightmap.Types.MOTION_BLOCKING,pos.getX(),pos.getZ())<=pos.getY();
                    }
                    @Override public boolean clear(Vec3 from,Vec3 to) {
                        return level.clip(new ClipContext(from,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,player))
                                .getType()==HitResult.Type.MISS;
                    }
                });
    }

    static Exposure sample(Vec3 eye,double lowerY,double windX,double windZ,boolean immersed,Access access) {
        var position=BlockPos.containing(eye);
        if(immersed||!access.loaded(position.getX()>>4,position.getZ()>>4)||!access.skyOpen(position))
            return Exposure.SHELTERED;
        double speed=Math.hypot(windX,windZ);
        if(speed<1e-6)return new Exposure(1,0);
        Vec3 upwind=new Vec3(-windX/speed*WIND_REACH,0,-windZ/speed*WIND_REACH);
        Vec3 lower=new Vec3(eye.x,Math.min(lowerY,eye.y),eye.z),upperEnd=eye.add(upwind),lowerEnd=lower.add(upwind);
        // Clip may query every crossed block. Check the entire tiny horizontal envelope before any such query.
        if(!loadedPath(eye,upperEnd,access))return new Exposure(1,0);
        double open=(access.clear(eye,upperEnd)?1:0)+(access.clear(lower,lowerEnd)?1:0);
        return new Exposure(1,open*.5);
    }

    private static boolean loadedPath(Vec3 from,Vec3 to,Access access) {
        int minX=((int)Math.floor(Math.min(from.x,to.x)))>>4,maxX=((int)Math.floor(Math.max(from.x,to.x)))>>4;
        int minZ=((int)Math.floor(Math.min(from.z,to.z)))>>4,maxZ=((int)Math.floor(Math.max(from.z,to.z)))>>4;
        for(int z=minZ;z<=maxZ;z++)for(int x=minX;x<=maxX;x++)if(!access.loaded(x,z))return false;
        return true;
    }
}
