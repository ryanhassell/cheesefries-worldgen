package org.realisticworldgen.client;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.fabric.AtmosphereContent;
import org.realisticworldgen.fabric.WorldgenContent;
import java.util.ArrayList;
import java.util.List;

/** R370. Water going into the air, and gas coming out of the ground under it.
 *
 *  STEAM FOG is the one every player has seen and nobody has seen in Minecraft: on a cold still morning, water that is
 *  warmer than the air over it evaporates into air that cannot hold it, and it condenses at once, so a river smokes.
 *  Every word of that is a condition the client can read -- cold country, dawn, no wind, open sky, a water surface -- and
 *  when all of them hold together the fog lies ON the water and is carried along it rather than rising off it. It is
 *  gone by mid-morning because the air has warmed, which is the same condition failing rather than a timer.
 *
 *  BUBBLES rise in strings, not streams, over ground that is making gas: a mud volcano's pools (R224), drowned peat, and
 *  the seeps at a brine pool. A string is a few bubbles from the same vent a moment apart, which is what marsh gas and a
 *  seep actually look like and what a steady column of bubbles does not. So a column that is chosen lets go a short run
 *  and then stops, rather than every column bubbling all the time.
 *
 *  A COAST FOG is the third, it is R377's, and it is the same condensation at a different scale: air that has crossed
 *  cold water arrives over warmer land already saturated, and when the land stops heating it the bank that has been
 *  sitting offshore all afternoon comes in with the sea breeze and pours over the first ridge it meets. So it wants a
 *  SEA UPWIND, the hour, and land rising behind the shore, and it is laid low on the ground on the landward side and
 *  thickest where the ground falls away again -- which is the pouring.
 *
 *  WHAT MAKES THE WATER COLD is R215's upwelling, which R377 names as the cause, and the client has no planet model to
 *  read it out of. It does not need one: the model has already WRITTEN the upwelling into the ground, by growing a
 *  kelp forest on it -- R215 places kelp by upwelling and productivity and by nothing else -- so a kelp forest within
 *  the survey is the model's own statement that cold water is rising here, read off the world exactly the way the rain
 *  curtain reads the rain shadow off a dry biome.
 *
 *  This replaced a test on the LAND's own temperature, which was wrong in a way worth recording, because it excluded
 *  by name the one coast this effect exists for. A fog coast is a HOT desert against a COLD sea -- Peru, Namibia, and
 *  R388's lomas, which is watered by this very bank -- and a gate that wanted the shore itself to be cool would have
 *  given a fog bank to every temperate beach in the world and none at all to the Atacama.
 *
 *  THE BANK IS A DAY, NOT AN HOUR, and that is what R377 asks for that was not here. A fog coast's day runs: offshore
 *  all afternoon, because the land is hotter than the sea and the breeze blows off the land; ashore at dusk, when that
 *  turns; thickening all night, because the land goes on cooling; DEEPEST AT FIRST LIGHT, which is why the camanchaca
 *  and the Namib's fog are both dawn things; and then burning off from underneath through the morning as the ground
 *  warms and the inversion lifts, so the last of it is a ceiling hanging on the high ground over a shore that is
 *  already clear. That curve is {@link org.realisticworldgen.planet.CoastalFog#strength}, and it lives there rather
 *  than here because R388's lomas is watered by THIS bank: the green band's ceiling is this bank's ceiling and the
 *  hours the band is wet are these hours, so the two read one number and cannot drift apart.
 *
 *  THE BANK OFFSHORE is the half a player sees first and from furthest away: a wall of white standing on the water,
 *  out where the water is, before any of it is over the land. It is the same fog at the same strength laid on the sea
 *  surface instead of on the ground -- R399: the FLUID's own top face, never a heightmap's answer.
 *
 *  AND THE INSIDE OF IT IS NOT A PARTICLE. A bank a player is standing in takes the visibility down to a few tens of
 *  metres in every direction at once, which no particle budget can pay for and which the game's own fog does for
 *  nothing. So this class also says how deep in the bank the player is ({@link Air.State#seaFog}), and {@link AirSky}
 *  turns that into fog. The puffs are what the bank looks like from OUTSIDE; the fog is what it looks like from in.
 *
 *  All of it comes off blocks that are really there, found by the same once-a-second survey of columns round the
 *  player. */
final class WaterAir implements AirEffect {
    static final int RADIUS=26,PROBES=14,GATE=20;
    /** Fog wants the air colder than the water. The client has no air temperature, so the biome's own coldness stands
     *  for it, as it does for {@link SpringSteam}: cold enough to snow is cold enough to steam a river. */
    static final double STILL=.018;
    /** The hours fog stands in: from well before dawn to a little after it. */
    static final int DAWN_FROM=21000,DAWN_TO=2000;
    /** The hours a coastal bank comes in, how far above the sea the shore may stand, and how far upwind the sea is
     *  looked for. All four are {@link org.realisticworldgen.planet.CoastalFog}'s, and the reason they moved there is
     *  that R388's lomas is watered by THIS bank: the green band's ceiling is the bank's ceiling, so the two read one
     *  number rather than each carrying its own copy of it. */
    static final int COAST_FROM=org.realisticworldgen.planet.CoastalFog.FROM,COAST_TO=org.realisticworldgen.planet.CoastalFog.TO,
            COAST_RISE=org.realisticworldgen.planet.CoastalFog.RISE,COAST_LOOK=org.realisticworldgen.planet.CoastalFog.LOOK;

    /** What a column offers. A seep bubbles, a fog-water column steams, a coast column takes the bank coming in over
     *  it, and a bank column is the bank still standing out on the water. */
    private record Spot(double x,double y,double z,byte kind) {}
    static final byte STEAM=0,SEEP=1,COAST=2,BANK=3;
    private final List<Spot> spots=new ArrayList<>();
    private int gate;
    private double fog,coast;

    @Override public String name() {return "water in the air";}
    @Override public double cap() {return 30;}

    @Override public double want(Air.State s) {
        // Fog: cold, still, near dawn, under open sky. All four, and it is strongest in the hour before sunrise.
        boolean dawn=s.timeOfDay>=DAWN_FROM||s.timeOfDay<=DAWN_TO;
        fog=s.freezing&&dawn&&s.wind<STILL&&s.skyOpen&&s.rain<.1F
                ?Math.clamp(1-s.wind/STILL,.2,1)*(s.timeOfDay>=DAWN_FROM?1:Math.clamp(1-(s.timeOfDay/(double)DAWN_TO),.25,1)):0;
        boolean seeps=s.nearby(WorldgenContent.MUD_VOLCANOES_BIOME)||s.nearby(WorldgenContent.BRINE_POOL_BIOME)
                ||s.nearby(Air.PEAT_BOG);
        // The bank's own day: nothing through the afternoon, ashore at dusk, deepest at first light, burnt off by
        // mid-morning. Over cold upwelling water, and never in rain, because rain is the air giving its water up some
        // other way. The model writes upwelling into the ground two ways: R215's kelp where the shallows are rocky, and
        // R387's hyperarid desert and R388's lomas where the coast is a desert. Kelp alone was the first gate, and the
        // lomas census found kelp within reach of 0 to 8 percent of lomas -- its rule wants rocky, shallow, cool water,
        // which a sandy desert coast mostly is not -- so the one coast the fog exists for would have stood clear.
        double hour=org.realisticworldgen.planet.CoastalFog.strength(s.timeOfDay);
        boolean upwelling=s.nearby(org.realisticworldgen.fabric.KelpForestContent.KELP_FOREST_BIOME)
                ||s.nearby(org.realisticworldgen.fabric.AtacamaContent.LOMAS_BIOME)
                ||s.nearby(org.realisticworldgen.fabric.AtacamaContent.HYPERARID_DESERT_BIOME);
        coast=hour>0&&upwelling&&s.skyOpen&&s.rain<.15F?hour:0;
        // R377. How deep in the bank the player themselves is standing, for the fog AirSky lays. One column read, and
        // only when there is a bank at all to be in.
        s.seaFog=coast>0?coast*inBank(s):0;
        if(s.underwater&&!seeps) {spots.clear();return 0;}
        if(fog<=0&&coast<=0&&!seeps) {spots.clear();return 0;}
        if(--gate<=0) {gate=GATE;survey(s,seeps);}
        if(spots.isEmpty()) return 0;
        double want=0;
        for(var spot:spots) want+=weight(s,spot);
        return want;
    }
    private double weight(Air.State s,Spot spot) {
        double near=Air.fade(s.distance(spot.x,spot.y,spot.z),12,RADIUS+12);
        return near*switch(spot.kind) {
            case SEEP->.5;
            case COAST->2.6*coast;
            // The bank standing on the water reads at a distance and from every angle at once, so it wants fewer
            // puffs than the pouring does, not more: R399's fourth fault was this lane paying twice for one picture.
            case BANK->1.5*coast;
            default->2.2*fog;
        };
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

    private void survey(Air.State s,boolean seeps) {
        spots.clear();
        var random=s.random;var pos=new BlockPos.MutableBlockPos();
        int px=s.player.getBlockX(),pz=s.player.getBlockZ();
        for(int i=0;i<PROBES;i++) {
            int x=px+random.nextInt(2*RADIUS+1)-RADIUS,z=pz+random.nextInt(2*RADIUS+1)-RADIUS;
            pos.set(x,s.player.getBlockY(),z);
            // Height, block, and fluid reads below are permitted only for an already-loaded sampled column.
            if(!s.level.hasChunkAt(pos))continue;
            // R399. The canopy is not the ground and it is not the water: ask for the column past the leaves, and ask
            // the FLUID whether it is wet rather than a heightmap or a biome.
            int top=s.top(x,z);
            double water=s.waterSurface(x,z);
            if(water==Air.DRY) {
                if(coast>0) landward(s,pos,x,z,top);
                continue;
            }
            if(!s.level.getBlockState(pos.set(x,top+1,z)).isAir()) continue;
            // R399. Steam lies ON the water, so it is born at the fluid's own top face.
            if(fog>0) spots.add(new Spot(x+.5,water+.02,z+.5,STEAM));
            // R377. The bank still out on the water, which is where it spends the whole afternoon and where a player
            // standing on the shore sees it first: on the sea's own surface, under the same inversion as the half
            // that has come ashore.
            if(coast>0&&water<s.level.getSeaLevel()+2) spots.add(new Spot(x+.5,water+.02,z+.5,BANK));
            if(!seeps) continue;
            // Gas comes out of what is rotting or seeping under the water, not out of the water.
            var bed=s.level.getBlockState(pos.set(x,top-1,z));
            boolean making=bed.is(WorldgenContent.PEAT)
                    ||bed.is(net.minecraft.world.level.block.Blocks.MUD)||bed.is(WorldgenContent.SPHAGNUM_MOSS);
            if(making&&random.nextFloat()<.5F) spots.add(new Spot(x+.5,top-.6,z+.5,SEEP));
        }
    }

    /** Land with the sea upwind of it: where a bank coming in off the water arrives. The column must stand above the
     *  sea, and the sea must lie the way the wind is coming from, or the bank would be going out rather than in. */
    private void landward(Air.State s,BlockPos.MutableBlockPos pos,int x,int z,int top) {
        int sea=s.level.getSeaLevel();
        if(top<sea||top>sea+COAST_RISE) return;
        // R399. And the ground it pours over must really be ground: a canopy is past the heightmap this asks now, but a
        // column whose top is not a block that stops motion is not land a fog bank can lie on either.
        if(!org.realisticworldgen.fabric.WorldgenContent.blocksMotion(s.level.getBlockState(pos.set(x,top,z)))) return;
        if(!seaUpwind(s,pos,x,z)) return;
        spots.add(new Spot(x+.5,top+1.0,z+.5,COAST));
    }

    @Override public void emit(Air.State s,double share) {
        if(spots.isEmpty()||share<=0) return;
        double total=0;
        for(var spot:spots) total+=weight(s,spot);
        if(total<=0) return;
        var random=s.random;
        for(var spot:spots) {
            int count=Air.count(s,share*weight(s,spot)/total);
            for(int i=0;i<count;i++) {
                if(spot.kind==SEEP) {
                    // A string: a few bubbles from one vent, close together and a moment apart, rather than a stream.
                    double x=spot.x+(random.nextDouble()-.5)*.25,z=spot.z+(random.nextDouble()-.5)*.25;
                    for(int b=0;b<2;b++) {
                        double y=spot.y+b*.35+random.nextDouble()*.2;
                        if(!s.inWater(x,y,z)||!Air.inSight(s,x,y,z)) break;
                        Air.draw(s,ParticleTypes.BUBBLE,x,y,z,0,.04+random.nextDouble()*.03,0);
                    }
                } else if(spot.kind==BANK) {
                    // Standing on the water, deeper than the bank ashore is -- there is nothing out there to break it
                    // up -- and drifting the way the breeze that will bring it in is already blowing.
                    double x=spot.x+(random.nextDouble()-.5)*5.5,z=spot.z+(random.nextDouble()-.5)*5.5;
                    double y=spot.y+random.nextDouble()*org.realisticworldgen.planet.CoastalFog.DEPTH*1.6;
                    if(!Air.inSight(s,x,y,z)) continue;
                    Air.draw(s,AtmosphereContent.FOG,x,y,z,
                            s.windX*3+(random.nextDouble()-.5)*.004,coast*.6,s.windZ*3+(random.nextDouble()-.5)*.004);
                } else if(spot.kind==COAST) {
                    // The bank pouring in: low on the ground, moving with the wind that brought it, and thicker in the
                    // hollows behind the ridge, because that is where it settles once it is over.
                    double x=spot.x+(random.nextDouble()-.5)*4.5,z=spot.z+(random.nextDouble()-.5)*4.5;
                    double y=spot.y+random.nextDouble()*(org.realisticworldgen.planet.CoastalFog.DEPTH-1);
                    if(!Air.inSight(s,x,y,z)) continue;
                    Air.draw(s,AtmosphereContent.FOG,x,y,z,
                            s.windX*4+(random.nextDouble()-.5)*.004,coast,s.windZ*4+(random.nextDouble()-.5)*.004);
                } else {
                    // Fog lies on the water: wide, low, and carried along the surface rather than up off it.
                    double x=spot.x+(random.nextDouble()-.5)*3.2,z=spot.z+(random.nextDouble()-.5)*3.2;
                    double y=spot.y+random.nextDouble()*1.1;
                    if(!Air.inSight(s,x,y,z)) continue;
                    Air.draw(s,AtmosphereContent.FOG,x,y,z,
                            s.windX*2.5+(random.nextDouble()-.5)*.004,fog,s.windZ*2.5+(random.nextDouble()-.5)*.004);
                }
            }
        }
    }
}
