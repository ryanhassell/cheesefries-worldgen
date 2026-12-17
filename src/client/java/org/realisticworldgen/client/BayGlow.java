package org.realisticworldgen.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.fabric.WorldgenContent;
import java.util.Comparator;

/** R212. The light of a bioluminescent bay: dinoflagellates flash blue when the water they drift in is disturbed, so the bay is
 *  dark water that lights up behind whatever moves through it — a boat's wake, a swimmer's arms, a fish darting away, an item
 *  dropped in, rain on the surface — and goes dark again within a second of it passing.
 *
 *  So nothing here lights the water by itself. Once a second it asks whether the bay's biome is anywhere round the player;
 *  while it is, every tick it takes the entities within {@link #RADIUS} blocks that moved more than {@link #STILL} of a block
 *  since the last tick, nearest first and at most {@link #MOVERS} of them (a rider is carried, and it is the boat under it
 *  that stirs the water), and for each one that is in bay water (in it, or floating on it, as a boat is) where the water is
 *  dark, it scatters flashes ({@link BioluminescenceParticle}) along the
 *  stretch of water the mover just crossed: round its body under the surface, or in the top of the water under a hull,
 *  more the faster it goes and the wider it is, and never above the surface. {@link #BUDGET} flashes a tick in all. In the
 *  rain a few random columns of bay water a tick flash where the drops land.
 *
 *  Dark is the light the water block itself gets: sky light less the night's darkening, or block light, at most
 *  {@link #DARK}. So the glow shows at night and under a roof, and fades as dawn comes; a torch on the shore washes it out
 *  round the torch, as shore lights do to Mosquito Bay's. No block emits light and the server does nothing. */
final class BayGlow {
    private BayGlow() {}
    static final int RADIUS=48,GATE=20,MOVERS=32,BUDGET=72,RAIN=4,DARK=org.realisticworldgen.fabric.BottledBioluminescenceItem.DARK;
    /** Blocks a tick below which a mover stirs nothing: a fish holding still, a boat at rest. */
    static final double STILL=.015;
    private static int gate;
    private static boolean active;

    static void tick(ClientLevel level) {
        var player=Minecraft.getInstance().player;
        if(player==null||player.level()!=level) return;
        var pos=new BlockPos.MutableBlockPos();
        if(--gate<=0) {
            gate=GATE;active=false;
            int y=level.getSeaLevel()-1;
            for(int dz=-1;dz<=1&&!active;dz++) for(int dx=-1;dx<=1&&!active;dx++)
                active=bay(level,pos.set(player.getBlockX()+dx*RADIUS/2,y,player.getBlockZ()+dz*RADIUS/2));
        }
        if(!active) return;
        var random=level.getRandom();
        var movers=level.getEntities((Entity)null,player.getBoundingBox().inflate(RADIUS,24,RADIUS),e->!e.isSpectator()&&!e.isPassenger()&&speed(e)>STILL);
        movers.sort(Comparator.comparingDouble(e->e.distanceToSqr(player)));
        int budget=BUDGET;
        for(int k=0;k<movers.size()&&k<MOVERS&&budget>0;k++) budget-=disturb(level,movers.get(k),random,pos,budget);
        // The shared local packet owns showers even while vanilla's global rain flag is clear.
        if(LocalWeatherView.rainIntensity(level,level.getRainLevel(1))>.04F)
            rain(level,player.getBlockX(),player.getBlockZ(),random,pos);
    }
    private static double speed(Entity e) {
        double dx=e.getX()-e.xo,dy=e.getY()-e.yo,dz=e.getZ()-e.zo;
        return Math.sqrt(dx*dx+dy*dy+dz*dz);
    }
    static boolean bay(ClientLevel level,BlockPos pos) {return level.getBiome(pos).is(WorldgenContent.BIOLUMINESCENT_BAY_BIOME);}
    static boolean dark(ClientLevel level,BlockPos pos) {return level.getMaxLocalRawBrightness(pos)<=DARK;}

    /** Flashes along the water one mover crossed this tick; how many were spawned. */
    private static int disturb(ClientLevel level,Entity e,RandomSource random,BlockPos.MutableBlockPos pos,int budget) {
        // The water it is in, or floats on.
        pos.set(e.getBlockX(),(int)Math.floor(e.getY()+.2),e.getBlockZ());
        if(!level.getFluidState(pos).is(FluidTags.WATER)) {
            pos.move(0,-1,0);
            if(!level.getFluidState(pos).is(FluidTags.WATER)) return 0;
        }
        if(!bay(level,pos)||!dark(level,pos)) return 0;
        int top=pos.getY();
        for(int up=0;up<12&&level.getFluidState(pos.set(pos.getX(),top+1,pos.getZ())).is(FluidTags.WATER);up++) top++;
        pos.set(pos.getX(),top,pos.getZ());
        double surface=top+level.getFluidState(pos).getHeight(level,pos);
        var box=e.getBoundingBox();
        double low=Math.max(box.minY,surface-3),high=Math.min(box.maxY,surface-.08);
        // A hull on the water stirs the top of it.
        if(low>high) {low=surface-.7;high=surface-.08;}
        double dx=e.getX()-e.xo,dy=e.getY()-e.yo,dz=e.getZ()-e.zo,speed=Math.sqrt(dx*dx+dy*dy+dz*dz);
        double width=e.getBbWidth();
        double wanted=Math.min(14,speed*16*(width+.4));
        int count=(int)wanted+(random.nextDouble()<wanted-Math.floor(wanted)?1:0);
        count=Math.min(count,budget);
        int made=0;
        for(int i=0;i<count;i++) {
            // Anywhere along the stretch it crossed, and a little behind it where the water it pushed still churns.
            double t=random.nextDouble()*1.6-.6;
            double reach=width/2+.3;
            double x=e.xo+dx*t+(random.nextDouble()*2-1)*reach,z=e.zo+dz*t+(random.nextDouble()*2-1)*reach;
            double y=low+random.nextDouble()*(high-low);
            if(!BioluminescenceParticle.submerged(level,x,y,z)) continue;
            level.addParticle(WorldgenContent.BIOLUMINESCENCE,x,y,z,dx,dy,dz);
            made++;
        }
        return Math.max(made,count>0?1:0);
    }

    /** A drop landing on dark bay water, at a few random columns round the player. */
    private static void rain(ClientLevel level,int px,int pz,RandomSource random,BlockPos.MutableBlockPos pos) {
        for(int i=0;i<RAIN;i++) {
            int x=px+random.nextInt(49)-24,z=pz+random.nextInt(49)-24;
            if(!level.hasChunk(x>>4,z>>4)) continue;
            // R399: past the canopy, or a bay with trees over its edge never sees the rain land on it.
            int top=org.realisticworldgen.fabric.Heights.top(level,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);
            pos.set(x,top,z);
            if(!level.getFluidState(pos).is(FluidTags.WATER)||!bay(level,pos)||!dark(level,pos)) continue;
            boolean reachesWater=LocalWeatherView.hasAuthoritativeSample(level)
                ?org.realisticworldgen.fabric.Heights.top(level,Heightmap.Types.MOTION_BLOCKING,x,z)<=top
                :level.isRainingAt(pos.set(x,top+1,z));
            if(!reachesWater) continue;
            double y=top+level.getFluidState(pos.set(x,top,z)).getHeight(level,pos)-.12;
            level.addParticle(WorldgenContent.BIOLUMINESCENCE,x+random.nextDouble(),y,z+random.nextDouble(),0,-.02,0);
        }
    }
}
