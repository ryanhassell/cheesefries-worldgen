package org.realisticworldgen.client;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ColorParticleOption;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.client.season.SeasonClient;
import org.realisticworldgen.client.season.SeasonalLeafColors;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

/** Leaves shed from loaded crowns. Deciduous trees lose a few colored leaves in autumn; fresh modeled gales shed
 *  source-colored leaves from every vanilla leaf species. This client cue never removes leaf blocks or writes worlds. */
final class AutumnLeaves implements AirEffect {
    private static final int RADIUS=22,PROBES=14,GATE=20;
    private static final double MAX_LEAVES=20;
    /** {@code fall} is the crown's leaf-fall rate from the season field (0 with the Seasonal Leaf Colors option off); {@code river} the river-leaf option its colour makes, or null. */
    private record Crown(long source,BlockState state,Direction face,SimpleParticleType autumn,boolean nearWater,double fall,ParticleOptions river) {}
    /** Ray distances of the near-water test, and how far below the crown's foot a water surface still counts. */
    static final int[] RAY_DISTANCES={2,4,7,11};
    static final int BELOW_FOOT=6,MAX_ROUTED_CROWNS=14;
    /** Answers whether the column at (x, z) has a water surface with y in [minY, maxY]. */
    interface WaterProbe {boolean water(int x,int z,int minY,int maxY);}
    record LeafRates(double autumn,double gale) {}
    record Point(double x,double y,double z) {}
    private final List<Crown> crowns=new ArrayList<>();
    private final WindGroundDebris ground=new WindGroundDebris();
    private Object lastLevel;
    private int gate;
    /** The share of the last survey's crowns that are near water, read by {@link RiverLeafDrift}; 0 until a survey ran. Client thread only. */
    private static double canopyShare;
    private static Object canopyLevel;
    /** SN-26: the mean leaf-fall rate of the surveyed near-water crowns, and the river-leaf options their colours make; same level and lifetime as {@link #canopyShare}. */
    private static double canopyFall;
    private static List<ParticleOptions> canopyRiver=List.of();
    private double autumnWant,galeWant,groundWant;

    @Override public String name(){return "wind-borne leaves and ground debris";}
    @Override public double cap(){return 32;}

    @Override public double want(Air.State s) {
        // Both emitters reject MINIMAL, and the river seeder has a zero cap.
        // Never reserve part of the shared budget for a draw that cannot run.
        boolean minimal=s.particles==ParticleStatus.MINIMAL;
        if(s.level!=lastLevel||minimal) {
            lastLevel=s.level;crowns.clear();gate=0;
            canopyLevel=null;canopyShare=0;canopyFall=0;canopyRiver=List.of();
            autumnWant=galeWant=groundWant=0;
            ground.reset(s.level);
        }
        if(minimal)return 0;
        // SN-26: the fall is the season field's, per crown (a green, flushing or tropical crown sheds nothing); off by default
        boolean leafColors=SeasonalLeafColors.enabled();
        boolean fallHere=leafColors&&SeasonClient.leafFallPossible(s.level,s.player.blockPosition());
        double gale=galeIntensity(s.localWeather,s.wind,s.rain);
        if((fallHere||gale>0)&&!s.underwater&&!s.underground&&--gate<=0){gate=GATE;survey(s,leafColors);}
        int autumnCrowns=0;double fallSum=0;
        for(var crown:crowns)if(crown.autumn!=null&&crown.fall>0){autumnCrowns++;fallSum+=crown.fall;}
        double autumn=fallHere&&autumnCrowns>0?intensity(fallSum/autumnCrowns,s.wind,s.rain):0;
        var rates=s.underwater||s.underground?new LeafRates(0,0):leafRates(crowns.size(),autumnCrowns,autumn,gale);
        autumnWant=rates.autumn;galeWant=WeatherVisuals.current().shedding(rates.gale);
        groundWant=ground.want(s);
        return autumnWant+galeWant+groundWant;
    }

    /**
     * The autumn shedding of a crown whose leaf-fall rate (the season field's {@code FoliageTint.leafFall}, 0..1) is
     * {@code fall}, today's breeze and rain. The calendar and the latitude are no longer read here: the field's colour
     * progress already carries both (0 in the tropics and before the colour, peak at full colour).
     */
    static double intensity(double fall,double wind,double rain) {
        double breeze=Math.clamp(wind/.05,0,1);
        return Math.clamp(fall,0,1)*(.25+.75*breeze)*(1-Math.clamp(rain,0,1)*.8);
    }

    /** Fresh local wind is required. Rain only weighs a gale down slightly; it cannot erase storm shedding. */
    static double galeIntensity(boolean localWeather,double wind,double rain) {
        if(!localWeather)return 0;
        double normalized=WindGroundDebris.windStrength(wind);
        double strong=Math.clamp((normalized-.25)/.75,0,1);
        return strong*strong*(1-.2*Math.clamp(rain,0,1));
    }

    /** Combines the gentle seasonal fall and the all-season gale without taking more than the leaf share of Air's cap. */
    static LeafRates leafRates(int crowns,int autumnCrowns,double autumnIntensity,double galeIntensity) {
        double autumn=Math.max(0,autumnCrowns)*Math.max(0,autumnIntensity)*.055;
        double gale=Math.max(0,crowns)*Math.max(0,galeIntensity)*1.35;
        double total=autumn+gale;
        if(total>MAX_LEAVES){double scale=MAX_LEAVES/total;autumn*=scale;gale*=scale;}
        return new LeafRates(autumn,gale);
    }

    private void survey(Air.State s,boolean leafColors) {
        crowns.clear();var pos=new BlockPos.MutableBlockPos();
        for(int n=0;n<PROBES;n++) {
            int x=s.player.getBlockX()+s.random.nextInt(2*RADIUS+1)-RADIUS;
            int z=s.player.getBlockZ()+s.random.nextInt(2*RADIUS+1)-RADIUS;
            if(!s.level.hasChunk(x>>4,z>>4))continue;
            // R399: deliberately read the canopy here because the leaf block itself is the shedding source.
            int y=org.realisticworldgen.fabric.Heights.top(s.level,Heightmap.Types.MOTION_BLOCKING,x,z);
            pos.set(x,y,z);var state=s.level.getBlockState(pos);
            if(!galeLeaf(state)||!s.level.canSeeSky(pos.above()))continue;
            var exposed=EnumSet.noneOf(Direction.class);
            for(var face:Direction.values()) {
                var outside=pos.relative(face);
                if(s.level.hasChunkAt(outside)&&s.level.getBlockState(outside).isAir())exposed.add(face);
            }
            if(exposed.isEmpty())continue;
            // A sunlit upper face counts for the bank survey, even if the crown
            // has no free edge from which a falling particle can leave.
            exposed.removeIf(face->!freeDrop(s,pos.relative(face),face));
            Direction face=releaseFace(exposed,s.windX,s.windZ,s.random);
            // At most 14 crowns per survey, one column underneath and up to 16 along the rays.
            boolean near=crowns.size()<MAX_ROUTED_CROWNS
                    &&nearWater(x,y,z,s.windX,s.windZ,(px,pz,lo,hi)->waterSurfaceIn(s.level,px,pz,lo,hi));
            double fall=leafColors?SeasonClient.leafFallRate(s.level,pos,state):0;
            // the river leaf wears the crown's own shown colour (the tint source, or the poplar sprite for a poplar crown)
            ParticleOptions river=near&&fall>0?RiverLeafParticle.riverOptionFor(vanillaLeafOption(state,s.level.getClientLeafTintColor(pos))):null;
            crowns.add(new Crown(pos.asLong(),state,face,autumnParticle(state),near,fall,river));
        }
        canopyLevel=s.level;canopyShare=share(crowns);
        double fallSum=0;int nearCount=0;var colours=new ArrayList<ParticleOptions>();
        for(var crown:crowns)if(crown.nearWater){nearCount++;fallSum+=crown.fall;if(crown.river!=null)colours.add(crown.river);}
        canopyFall=nearCount==0?0:fallSum/nearCount;canopyRiver=colours;
        // Keep the river seeder's survey above intact. Only viable releases bid for particles.
        crowns.removeIf(crown->crown.face==null);
    }

    private static double share(List<Crown> crowns) {
        if(crowns.isEmpty())return 0;
        int near=0;
        for(var crown:crowns)if(crown.nearWater)near++;
        return near/(double)crowns.size();
    }

    /** Share of the surveyed crowns near water (0 to 1) for this level; the river-leaf seeder's canopy term. */
    static double canopyShare(Object level) {return level==canopyLevel?canopyShare:0;}

    /** SN-26: the mean leaf-fall rate of the surveyed crowns near water (0 to 1) for this level; the river-leaf seeder's autumn term. */
    static double canopyFall(Object level) {return level==canopyLevel?canopyFall:0;}

    /** SN-26: the river-leaf options of the surveyed shedding crowns near water for this level (the colours the bank wears), possibly empty. */
    static List<ParticleOptions> canopyRiver(Object level) {return level==canopyLevel?canopyRiver:List.of();}

    /**
     * Directly under the crown, then four rays along the wind and its quarter turns at distances 2, 4, 7 and 11.
     * A probe hits when the column there has a water surface between the crown's foot and six blocks below it.
     * Calm air tests along +x so a still crown by a lake still routes.
     */
    static boolean nearWater(int x,int footY,int z,double windX,double windZ,WaterProbe probe) {
        if(probe.water(x,z,footY-BELOW_FOOT,footY))return true;
        double len=Math.hypot(windX,windZ);
        double dx=len>1e-9?windX/len:1,dz=len>1e-9?windZ/len:0;
        for(int ray=0;ray<4;ray++) {
            for(int distance:RAY_DISTANCES) {
                int px=x+(int)Math.round(dx*distance),pz=z+(int)Math.round(dz*distance);
                if(probe.water(px,pz,footY-BELOW_FOOT,footY))return true;
            }
            double t=dx;dx=-dz;dz=t;
        }
        return false;
    }

    static boolean waterSurfaceIn(net.minecraft.client.multiplayer.ClientLevel level,int x,int z,int minY,int maxY) {
        if(!level.hasChunk(x>>4,z>>4))return false;
        // The source survey needs the leaves. The water test needs the surface below them.
        int top=org.realisticworldgen.fabric.Heights.top(level,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);
        if(top<minY||top>maxY)return false;
        return level.getFluidState(new BlockPos(x,top,z)).is(net.minecraft.tags.FluidTags.WATER);
    }

    /**
     * The particle a crown's leaf is emitted as: the river leaf when the crown is near water, the per-player river-leaf
     * setting allows it and the soft cap has room (a leaf the river_leaf sprites cannot wear, such as cherry, stays vanilla).
     */
    static ParticleOptions routed(ParticleOptions vanilla,boolean nearWater,boolean roomForRiverLeaf) {
        if(!nearWater||!roomForRiverLeaf)return vanilla;
        var river=RiverLeafParticle.riverOptionFor(vanilla);
        return river!=null?river:vanilla;
    }

    /**
     * The vanilla particle a leaf block drops, as {@code FallingParticlesLeavesBlock.spawnFallingLeavesParticle} builds it
     * (design 3.8, {@code FallingLeavesRiverMixin}): the poplars their own particle, every tinted block the client leaf tint
     * at its position. Null for a block with no falling-leaf particle that this class knows.
     */
    static ParticleOptions vanillaLeafOption(BlockState state,int clientLeafTint) {
        if(state.getBlock() instanceof net.minecraft.world.level.block.TintedParticleLeavesBlock)
            return ColorParticleOption.create(ParticleTypes.TINTED_LEAVES,clientLeafTint);
        if(state.is(Blocks.RED_POPLAR_LEAVES))return ParticleTypes.RED_POPLAR_LEAVES;
        if(state.is(Blocks.ORANGE_POPLAR_LEAVES))return ParticleTypes.ORANGE_POPLAR_LEAVES;
        if(state.is(Blocks.YELLOW_POPLAR_LEAVES))return ParticleTypes.YELLOW_POPLAR_LEAVES;
        return null;
    }

    private static boolean galeLeaf(BlockState state) {
        return state!=null&&state.is(BlockTags.LEAVES);
    }

    /** The outside cell is loaded air. A side needs room to descend, including onto water. */
    private static boolean freeDrop(Air.State s,BlockPos outside,Direction face) {
        if(face==Direction.UP)return false;
        if(face==Direction.DOWN)return true;
        var below=s.level.getBlockState(outside.below());
        return below.isAir()||below.is(Blocks.WATER);
    }

    /** Never drop onto the crown itself. Prefer the downwind edge, then the
     *  underside. Randomize ties so a calm crown can shed from any free edge. */
    static Direction releaseFace(EnumSet<Direction> open,double windX,double windZ,RandomSource random) {
        Direction chosen=null;int count=0;double best=0;
        for(var face:open) {
            if(face==Direction.UP)continue;
            double score=windX*face.getStepX()+windZ*face.getStepZ();
            if(score<best)continue;
            if(score>best){best=score;count=0;}
            if(random.nextInt(++count)==0)chosen=face;
        }
        if(best==0&&(windX!=0||windZ!=0)&&open.contains(Direction.DOWN))return Direction.DOWN;
        return chosen;
    }

    static SimpleParticleType autumnParticle(BlockState state) {
        if(state.is(Blocks.RED_POPLAR_LEAVES)||state.is(Blocks.DARK_OAK_LEAVES))
            return ParticleTypes.RED_POPLAR_LEAVES;
        if(state.is(Blocks.ORANGE_POPLAR_LEAVES)||state.is(Blocks.OAK_LEAVES))
            return ParticleTypes.ORANGE_POPLAR_LEAVES;
        if(state.is(Blocks.YELLOW_POPLAR_LEAVES)||state.is(Blocks.BIRCH_LEAVES))
            return ParticleTypes.YELLOW_POPLAR_LEAVES;
        return null;
    }

    /** Uses the same native leaf particles and tint inputs as vanilla leaf blocks, without seasonal recoloring. */
    private static ParticleOptions galeParticle(Air.State s,BlockState state,BlockPos source) {
        if(state.is(Blocks.CHERRY_LEAVES))return ParticleTypes.CHERRY_LEAVES;
        if(state.is(Blocks.PALE_OAK_LEAVES))return ParticleTypes.PALE_OAK_LEAVES;
        if(state.is(Blocks.RED_POPLAR_LEAVES))return ParticleTypes.RED_POPLAR_LEAVES;
        if(state.is(Blocks.ORANGE_POPLAR_LEAVES))return ParticleTypes.ORANGE_POPLAR_LEAVES;
        if(state.is(Blocks.YELLOW_POPLAR_LEAVES))return ParticleTypes.YELLOW_POPLAR_LEAVES;
        // The colour is sampled once, here: the leaf's own colour (ClientLevelLeafTintMixin: spruce and birch constants, the biome foliage
        // for the rest, the seasonal look when that option is on).
        int color=s.level.getClientLeafTintColor(source);
        return ColorParticleOption.create(ParticleTypes.TINTED_LEAVES,color);
    }

    static Point emissionPoint(BlockPos source,Direction face,double firstTangent,double secondTangent) {
        // The largest 26.3 falling leaves are .15 wide and tall. Clear the
        // source even underneath it and keep the whole particle in the opening.
        double a=Math.clamp(firstTangent,-.32,.32),b=Math.clamp(secondTangent,-.32,.32);
        double x=source.getX()+.5+face.getStepX()*.68;
        double y=source.getY()+.5+face.getStepY()*.68;
        double z=source.getZ()+.5+face.getStepZ()*.68;
        return switch(face.getAxis()) {
            case X->new Point(x,y+a,z+b);
            case Y->new Point(x+a,y,z+b);
            case Z->new Point(x+a,y+b,z);
        };
    }

    @Override public void emit(Air.State s,double share) {
        double total=autumnWant+galeWant+groundWant;if(total<=0)return;
        ground.emit(s,share*groundWant/total);
        if(crowns.isEmpty()||!WindGroundDebris.allowsParticles(s))return;
        emitLeaves(s,share*autumnWant/total,true);
        emitLeaves(s,share*galeWant/total,false);
    }

    private void emitLeaves(Air.State s,double share,boolean autumn) {
        if(share<=0)return;
        int count=Air.count(s,share);
        for(int n=0,attempts=0;n<count&&attempts<count*4;attempts++) {
            var crown=crowns.get(s.random.nextInt(crowns.size()));
            if(autumn&&(crown.autumn==null||crown.fall<=0))continue;
            var source=BlockPos.of(crown.source);var outside=source.relative(crown.face);
            if(!s.level.hasChunkAt(source)||!s.level.hasChunkAt(outside)
                    ||!s.level.getBlockState(source).equals(crown.state)
                    ||!s.level.getBlockState(outside).isAir()||!freeDrop(s,outside,crown.face)
                    ||s.windX*crown.face.getStepX()+s.windZ*crown.face.getStepZ()<0
                    ||!s.level.canSeeSky(source.above()))continue;
            var point=emissionPoint(source,crown.face,s.random.nextDouble()*.64-.32,s.random.nextDouble()*.64-.32);
            if(!Air.inSight(s,point.x,point.y,point.z))continue;
            ParticleOptions option=autumn?crown.autumn:galeParticle(s,crown.state,source);
            double gale=WindGroundDebris.windStrength(s.wind);
            boolean room=ParticleSettings.enabled(org.realisticworldgen.fabric.RiverLifeContent.RIVER_LEAF)
                    &&RiverLeafParticle.canSpawn(s.level,s.particles);
            var routed=routed(option,crown.nearWater,room);
            if(routed!=option) {
                // A river leaf takes the wind and the gale as its birth arguments and runs its own motion.
                var river=Minecraft.getInstance().particleEngine.createParticle(routed,point.x,point.y,point.z,s.windX,gale,s.windZ);
                if(river!=null){n++;continue;}
            }
            // Keep the species sprite and tint. The optional layer drives only these particles.
            var leaf=Minecraft.getInstance().particleEngine.createParticle(option,point.x,point.y,point.z,0,0,0);
            if(leaf==null)continue;
            WeatherVisuals.current().carry(leaf, s.random.nextDouble() * 2 * Math.PI);
            n++;
        }
    }
}
