package org.realisticworldgen.client;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.FluidTags;
import org.realisticworldgen.fabric.WorldgenContent;
import java.util.ArrayList;
import java.util.List;

/** The coastal weather signal and gas seeps share a survey of open water.
 * Condensation is rendered once by the camera layer. Seeps still emit bubbles. */
final class WaterAir implements AirEffect {
    static final int RADIUS=26, PROBES=14, GATE=20;
    static final int COAST_RISE=org.realisticworldgen.planet.CoastalFog.RISE;
    static final int COAST_LOOK=org.realisticworldgen.planet.CoastalFog.LOOK;
    private static final Identifier BUBBLE_LAKES=Identifier.parse("realistic_worldgen:bubble_lakes");
    private record Spot(double x,double y,double z) {}
    private final List<Spot> spots=new ArrayList<>();
    private int gate;
    private Object level;

    @Override public String name() {return "water in the air";}
    @Override public double cap() {return 30;}

    @Override public double want(Air.State s) {
        if (level != s.level) { level=s.level; spots.clear(); gate=0; }
        boolean seeps=s.nearby(WorldgenContent.MUD_VOLCANOES_BIOME)||s.nearby(WorldgenContent.BRINE_POOL_BIOME)
                ||s.nearby(Air.PEAT_BOG);
        double hour=org.realisticworldgen.planet.CoastalFog.strength(s.timeOfDay);
        boolean upwelling=s.nearby(org.realisticworldgen.fabric.KelpForestContent.KELP_FOREST_BIOME)
                ||s.nearby(org.realisticworldgen.fabric.AtacamaContent.LOMAS_BIOME)
                ||s.nearby(org.realisticworldgen.fabric.AtacamaContent.HYPERARID_DESERT_BIOME);
        double coast=hour>0&&upwelling&&s.skyOpen&&s.rain<.15F?hour:0;
        // R377. How deep in the bank the player themselves is standing, for the fog AirSky lays. One column read, and
        // only when there is a bank at all to be in.
        s.seaFog=coast>0?coast*inBank(s):0;
        if(!seeps) {spots.clear(); gate=0; return 0;}
        if(--gate<=0) {gate=GATE; survey(s);}
        double want=0;
        for(var spot:spots) want+=weight(s,spot);
        return want;
    }

    private double weight(Air.State s,Spot spot) {
        return .5 * Air.fade(s.distance(spot.x,spot.y,spot.z),12,RADIUS+12);
    }

    /** R377. How deep in the coastal bank the player is standing, 0 to 1.
     *
     *  Two conditions and nothing else, both of them the bank's own physics. The player must be UNDER THE INVERSION,
     *  which is {@link org.realisticworldgen.planet.CoastalFog#RISE} above the sea and is the ceiling the bank cannot
     *  rise past -- walk above it and you walk out into clear air with the white below you, which is the single most
     *  recognisable thing a fog coast does and is exactly the line R388's lomas band is drawn at. And there must be
     *  OPEN WATER TO WINDWARD, because this is a thing of the shore: the bank is carried in by the sea breeze and the
     *  land it crosses warms it, so well inland of the last water there is none of it.
     *
     *  Thickest at the sea's own level and thinning to nothing at the ceiling, so a player climbing a coastal hill
     *  walks up out of it rather than through a wall. */
    private double inBank(Air.State s) {
        int sea=s.level.getSeaLevel();
        double under=(sea+COAST_RISE-s.y)/COAST_RISE;
        if(!(under>0)) return 0;
        if(!seaUpwind(s,s.scratch,s.player.getBlockX(),s.player.getBlockZ())) return 0;
        return Air.fade(1-Math.clamp(under,0,1),.25,1);
    }

    /** Whether open water lies {@link #COAST_LOOK} blocks to windward of a column. R399: asked of the FLUID at the
     *  sea's own level, never of a biome and never of a heightmap that would answer with a canopy. */
    private boolean seaUpwind(Air.State s,BlockPos.MutableBlockPos pos,int x,int z) {
        double length=Math.hypot(s.windX,s.windZ);
        if(length<1e-6) return false;
        int ux=(int)Math.round(-s.windX/length*COAST_LOOK),uz=(int)Math.round(-s.windZ/length*COAST_LOOK);
        pos.set(x+ux,s.level.getSeaLevel(),z+uz);
        // This windward answer is visual evidence only. Never load the distant column to manufacture it.
        return s.level.hasChunkAt(pos)&&s.level.getFluidState(pos).is(FluidTags.WATER);
    }

    private void survey(Air.State s) {
        spots.clear();
        var random=s.random;var pos=new BlockPos.MutableBlockPos();
        int px=s.player.getBlockX(),pz=s.player.getBlockZ();
        for(int i=0;i<PROBES;i++) {
            int x=px+random.nextInt(2*RADIUS+1)-RADIUS,z=pz+random.nextInt(2*RADIUS+1)-RADIUS;
            // Height, block, and fluid reads below are permitted only for an already-loaded sampled column.
            var chunk=s.level.getChunkSource().getChunkNow(x>>4,z>>4);
            if(chunk==null)continue;
            // R399. The canopy is not the ground and it is not the water: ask for the column past the leaves, and ask
            // the FLUID whether it is wet rather than a heightmap or a biome.
            int top=s.top(x,z);
            double water=s.waterSurface(x,z);
            if(water==Air.DRY || !s.level.getBlockState(pos.set(x,top+1,z)).isAir()) continue;
            // Gas comes out of what is rotting or seeping under the water, not out of the water.
            var bed=s.level.getBlockState(pos.set(x,top-1,z));
            boolean making=bed.is(WorldgenContent.PEAT)
                    ||bed.is(net.minecraft.world.level.block.Blocks.MUD)||bed.is(WorldgenContent.SPHAGNUM_MOSS);
            if(!making || random.nextFloat()>=.5F) continue;
            // A nearby bog can enable this survey across a biome boundary. Leave the actual
            // Bubble Lake column to Biomes, including while its bed changes between surveys.
            if(chunk.getBiome(x,top,z).is(BUBBLE_LAKES)) continue;
            spots.add(new Spot(x+.5,top-.6,z+.5));
        }
    }

    @Override public void emit(Air.State s,double share) {
        if(spots.isEmpty()||share<=0) return;
        double total=0;
        for(var spot:spots) total+=weight(s,spot);
        if(total<=0) return;
        var random=s.random;
        // A pair still rises together, but costs two slots. Choose its vent by the
        // same distance weight used to bid and spend an odd last slot on a single bubble.
        int count=Air.count(s,share);
        for(int i=0;i<count;i+=2) {
            double pick=random.nextDouble()*total;
            var spot=spots.getLast();
            for(var candidate:spots) {
                pick-=weight(s,candidate);
                if(pick<0) {spot=candidate;break;}
            }
            double x=spot.x+(random.nextDouble()-.5)*.25,z=spot.z+(random.nextDouble()-.5)*.25;
            for(int b=0;b<2&&i+b<count;b++) {
                double y=spot.y+b*.35+random.nextDouble()*.2;
                if(!s.inWater(x,y,z)||!Air.inSight(s,x,y,z)) break;
                Air.draw(s,ParticleTypes.BUBBLE,x,y,z,0,.04+random.nextDouble()*.03,0);
            }
        }
    }
}
