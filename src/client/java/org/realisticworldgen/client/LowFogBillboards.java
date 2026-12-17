package org.realisticworldgen.client;
import net.minecraft.core.BlockPos;
import org.realisticworldgen.fabric.AtmosphereContent;
/** Visible foot-level layers sampled from LocalGroundMist's existing density authority. */
final class LowFogBillboards implements AirEffect{
 public String name(){return "spatial low fog layers";}public double cap(){return 7;}public double want(Air.State s){return Math.min(cap(),LocalGroundMist.density(s.x,s.y,s.z)*9);}
 public void emit(Air.State s,double share){int count=Air.count(s,share);for(int i=0;i<count;i++){var p=LowFogBillboardGeometry.sample(i,count,s.time,s.windX,s.windZ);int x=(int)Math.floor(s.x+p.dx()),z=(int)Math.floor(s.z+p.dz());var at=new BlockPos(x,s.player.getBlockY(),z);if(!s.level.hasChunkAt(at))continue;double y=s.top(x,z)+1+p.height();int roof=org.realisticworldgen.fabric.Heights.free(s.level,net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,x,z);if(!LowFogBillboardGeometry.skyExposed(roof,y))continue;double density=LocalGroundMist.density(x+.5,y,z+.5);if(density<.08||!Air.inSight(s,x+.5,y,z+.5))continue;Air.draw(s,AtmosphereContent.FOG,x+.5,y,z+.5,s.windX*.7,density,s.windZ*.7);}}
}
