package org.realisticworldgen.fabric.bird;

import org.realisticworldgen.fabric.Heights;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.fabric.bird.BirdBurrowBlock.Bank;
import org.realisticworldgen.fabric.mob.MobSpawns;
import org.realisticworldgen.fabric.mob.Spots;
import org.realisticworldgen.fabric.wood.TreeHollowBlock;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Predicate;

/** BIRDS-NESTS 2.2 and 2.9 (BN-9). WHERE EACH BIRD'S REAL NEST SITE IS FOUND: pure finders over {@link Spots#scan}, none
 *  of them a block scan. Each one looks from at most {@link #ANCHORS} random points inside its reach and tests at most
 *  {@link #PER_ANCHOR} columns round each, so a finder costs {@link #TRIES} column tests at the very most however far it
 *  reaches (the bore path of {@code Hollows.nestSite} does the same with 40 samples), then {@link Spots#pick}s among the
 *  hits by a soft score and refuses cells somebody else has claimed. The rules are written over {@link Terrain}, a small
 *  view of the world, so a test builds a fake level and asserts that only LEGAL cells ever come back.
 *
 *  The sites (the table of 2.2): a kingfisher's tunnel in a vertical earth bank over water ({@link Finder#BANK_BURROW}); a
 *  burrowing owl's burrow in level ground, one of a colony 6 to 12 apart ({@link Finder#GROUND_BURROW}); a canyon wren's
 *  ledge ({@link Finder#LEDGE}); a snow bunting's crevice ({@link Finder#CREVICE}); a flamingo's mud mound at the water's
 *  edge ({@link Finder#MOUND}); a swiftlet's cup on a cave wall in the dark ({@link Finder#WALL_CUP}); a ptarmigan's scrape
 *  ({@link Finder#GROUND}); and a hollow nobody lives in ({@link Finder#VACANT_HOLLOW}). The canopy and the bore are the
 *  old paths in {@link Nests}. */
public final class NestSites {
    private NestSites() {}

    /** The most columns one finder tests, and how they are shared out. */
    public static final int ANCHORS=5,PER_ANCHOR=8,TRIES=ANCHORS*PER_ANCHOR;
    /** How far from the bird a finder looks. */
    public static final int REACH=28;
    /** A burrowing owl colony: burrows this far apart, and no more of them than this. */
    public static final int COLONY_NEAR=6,COLONY_FAR=12,COLONY_MOST=4;
    /** How far from water a duck's hollow may be, and how far the flamingo's mound may be from the wading water. */
    public static final int DUCK_WATER=12,MOUND_WATER=4;
    /** PF-W1I: a dipper's ledge or crevice lies within this many blocks of river water. */
    public static final int DIPPER_WATER=3;

    /** Which site finder a bird uses. {@link #CANOPY} and {@link #BORE} are the old paths in {@link Nests}. */
    public enum Finder {
        CANOPY,BORE,GROUND,LEDGE,CREVICE,MOUND,BANK_BURROW,GROUND_BURROW,WALL_CUP,VACANT_HOLLOW,
        /** The duck: a vacant hollow within 12 of water and 28 of the bird, else a scrape on the ground. */
        HOLLOW_OR_GROUND;

        /** The finder a nest kind uses when the bird names none. */
        public static Finder of(BirdNestBlock.Kind nest,boolean bores) {
            return switch(nest) {
                case PLATFORM,CUP,WOVEN->CANOPY;
                case SCRAPE,CARRY->GROUND;
                case LEDGE->LEDGE;
                case CREVICE->CREVICE;
                case MOUND->MOUND;
                case BURROW->BANK_BURROW;
                case WALL->WALL_CUP;
                case HOLLOW->bores?BORE:VACANT_HOLLOW;
            };
        }
    }

    /** A site: the cell, and the way it faces (the mouth of a bank burrow, the wall a cup is glued to, UP for a ground
     *  burrow); null for a site that has no direction. */
    public record Found(BlockPos pos,Direction facing) {}

    /** The world as the finders see it. Extends {@link Spots.Env} so {@link Spots#scan} reads it directly. */
    public interface Terrain extends Spots.Env {
        /** Nothing here a nest could not replace (air, a snow layer, a plant), and no fluid. */
        boolean air(BlockPos pos);
        /** A full sturdy block that holds a nest up and walls a burrow in. */
        boolean solid(BlockPos pos);
        boolean water(BlockPos pos);
        /** The earth a bird can dig in, or null. */
        Bank earth(BlockPos pos);
        /** Rock a cup glues to and a crevice is walled with. */
        boolean stone(BlockPos pos);
        /** A floor a scrape is made on: grass, moss, gravel, snow, sand, dirt, bare shore rock. */
        boolean ground(BlockPos pos);
        /** A base for a mud mound: mud, clay, sand, a salt flat. */
        boolean flat(BlockPos pos);
        /** No sky light and little block light. */
        boolean dark(BlockPos pos);
        /** Open to the sky. */
        boolean sky(BlockPos pos);
        /** A tree hollow with no clutch and nobody's larder in it. */
        boolean hollowVacant(BlockPos pos);
        /** A flower in BLOOM within {@link #BLOOM_REACH} of the cell (the hummingbird prefers such a hollow); false for a terrain that cannot say. */
        default boolean bloomNear(BlockPos pos) {return false;}
    }

    // ---------------------------------------------------------------------------------------------- the dispatcher

    /** The site for a finder, or null. {@code species} is the bird (the duck wants water, the owl wants a colony);
     *  {@code mates} are the burrows of its colony already standing; {@code free} says whether a cell is unclaimed. */
    public static Found find(Terrain t,Finder finder,BirdEggs.Species species,BlockPos from,RandomSource random,
                             Collection<BlockPos> mates,Predicate<BlockPos> free) {
        // The dipper's nest (a ledge or a crevice) is within DIPPER_WATER blocks of the stream, whichever finder the kind names.
        if(species==BirdEggs.Species.DIPPER) return dipperNest(t,from,random,free);
        return switch(finder) {
            case BANK_BURROW->bankBurrow(t,from,random,free);
            case GROUND_BURROW->groundBurrow(t,from,random,mates,free);
            case LEDGE->ledge(t,from,random,free);
            case CREVICE->crevice(t,from,random,free);
            case MOUND->mound(t,from,random,free);
            case WALL_CUP->wallCup(t,from,random,free);
            case GROUND->ground(t,from,random,free);
            case VACANT_HOLLOW->vacantHollow(t,from,species,random,free);
            case HOLLOW_OR_GROUND->{
                var hollow=vacantHollow(t,from,species,random,free);
                yield hollow!=null?hollow:ground(t,from,random,free);
            }
            // The canopy and the bore are the old paths in Nests.
            case CANOPY,BORE->null;
        };
    }

    // ---------------------------------------------------------------------------------------------- the finders

    // Spots.scan and Nests.fresh check the candidate chunk. Only an edge or corner
    // can put a required wall, mouth or water check in a different chunk.
    private static boolean burrowSidesLoaded(Terrain t,BlockPos p) {
        int x=p.getX()&15,z=p.getZ()&15;
        return (x!=0||t.loaded(p.west()))&&(x!=15||t.loaded(p.east()))
                &&(z!=0||t.loaded(p.north()))&&(z!=15||t.loaded(p.south()));
    }

    /** A kingfisher's burrow: an earth cell in a vertical bank, flanked, roofed and backed by solid ground, with air in
     *  front, two or more blocks above the water (or a beach that has water beside it) below. */
    public static Found bankBurrow(Terrain t,BlockPos from,RandomSource random,Predicate<BlockPos> free) {
        return choose(t,from,random,free,6,p->bankFace(t,p)!=null,p->-horizontal(from,p)/16.0,p->bankFace(t,p));
    }
    /** The way a bank burrow at {@code p} would face, or null when the cell is not a legal bank face. */
    public static Direction bankFace(Terrain t,BlockPos p) {
        if(t.earth(p)==null||!t.solid(p.above())||!t.solid(p.below())||!burrowSidesLoaded(t,p)) return null;
        for(var d:Direction.Plane.HORIZONTAL) {
            var front=p.relative(d);
            if(!t.air(front)) continue;
            if(!t.solid(p.relative(d.getOpposite()))||!t.solid(p.relative(d.getClockWise()))||!t.solid(p.relative(d.getCounterClockWise()))) continue;
            if(waterBelow(t,front,p.getY())) return d;
        }
        return null;
    }
    /** Water at least two blocks under the mouth, or a beach of sand or gravel with water beside it. */
    static boolean waterBelow(Terrain t,BlockPos front,int mouthY) {
        for(int k=1;k<=8;k++) {
            var c=front.below(k);
            if(t.air(c)) continue;
            if(t.water(c)) return mouthY-c.getY()>=2;
            var bank=t.earth(c);
            return (bank==Bank.SAND||bank==Bank.GRAVEL)&&mouthY-c.getY()>=2&&waterWithin(t,c,MOUND_WATER,0);
        }
        return false;
    }

    /** A burrowing owl's burrow: sand or earth open to the sky on solid ground. A colony keeps its burrows 6 to 12 apart
     *  and holds {@link #COLONY_MOST} at most; the first burrow of a colony goes anywhere. */
    public static Found groundBurrow(Terrain t,BlockPos from,RandomSource random,Collection<BlockPos> mates,Predicate<BlockPos> free) {
        if(mates!=null&&mates.size()>=COLONY_MOST) return null;
        return choose(t,from,random,free,6,p->groundBurrowLegal(t,p)&&colonyOk(p,mates),p->-horizontal(from,p)/16.0,p->Direction.UP);
    }
    static boolean groundBurrowLegal(Terrain t,BlockPos p) {
        var bank=t.earth(p);
        if(bank!=Bank.DIRT&&bank!=Bank.COARSE_DIRT&&bank!=Bank.SAND&&bank!=Bank.RED_SAND) return false;
        if(!t.air(p.above())||!t.sky(p.above())||!t.solid(p.below())||!burrowSidesLoaded(t,p)) return false;
        for(var d:Direction.Plane.HORIZONTAL) if(t.water(p.relative(d))) return false;
        return true;
    }
    static boolean colonyOk(BlockPos p,Collection<BlockPos> mates) {
        if(mates==null||mates.isEmpty()) return true;
        double nearest=Double.MAX_VALUE;
        for(var m:mates) {
            double d=horizontal(m,p);
            if(d<COLONY_NEAR) return false;
            nearest=Math.min(nearest,d);
        }
        return nearest<=COLONY_FAR;
    }

    /** A canyon wren's ledge: an empty cell on top of a block that juts from a rock wall, with a drop off at least one
     *  side and at most three, and rock behind it. An overhang scores higher. */
    public static Found ledge(Terrain t,BlockPos from,RandomSource random,Predicate<BlockPos> free) {
        return choose(t,from,random,free,16,p->ledgeLegal(t,p),
                p->(t.solid(p.above())||t.solid(p.above(2))?1.0:0.0)-horizontal(from,p)/16.0,p->null);
    }
    static boolean ledgeLegal(Terrain t,BlockPos p) {
        if(!t.air(p)||!t.solid(p.below())||!t.stone(p.below())) return false;
        int open=0;boolean wall=false;
        for(var d:Direction.Plane.HORIZONTAL) {
            var side=p.relative(d);
            if(t.stone(side)&&t.solid(side)) wall=true;
            if(t.air(side)&&t.air(side.below())) open++;
        }
        return wall&&open>=1&&open<=3;
    }

    /** PF-W1I. A dipper's nest: a LEDGE or a CREVICE (the better scoring of the two) within {@link #DIPPER_WATER} blocks of water. */
    public static Found dipperNest(Terrain t,BlockPos from,RandomSource random,Predicate<BlockPos> free) {
        return choose(t,from,random,free,16,p->dipperCell(t,p),p->-horizontal(from,p)/16.0,p->null);
    }
    /** Whether a dipper's nest may stand in this cell (public so the tests ask the same). */
    public static boolean dipperCell(Terrain t,BlockPos p) {
        return (ledgeLegal(t,p)||creviceLegal(t,p))&&waterWithin(t,p,DIPPER_WATER,2);
    }

    /** A snow bunting's crevice: an empty cell on solid ground with rock on three or more of its four sides and its
     *  roof, and at least one way in. */
    public static Found crevice(Terrain t,BlockPos from,RandomSource random,Predicate<BlockPos> free) {
        return choose(t,from,random,free,12,p->creviceLegal(t,p),p->-horizontal(from,p)/16.0,p->null);
    }
    static boolean creviceLegal(Terrain t,BlockPos p) {
        if(!t.air(p)||!t.solid(p.below())) return false;
        int rock=0,air=0;
        for(var d:Direction.Plane.HORIZONTAL) {
            var side=p.relative(d);
            if(t.stone(side)) rock++;
            else if(t.air(side)) air++;
        }
        if(t.stone(p.above())) rock++;
        else if(t.air(p.above())) air++;
        return rock>=3&&air>=1;
    }

    /** A flamingo's mound: an empty dry cell on mud, clay, sand or a salt flat with wading water within four blocks. */
    public static Found mound(Terrain t,BlockPos from,RandomSource random,Predicate<BlockPos> free) {
        return choose(t,from,random,free,4,p->moundLegal(t,p),p->-horizontal(from,p)/16.0,p->null);
    }
    /** BN-13. Whether a flamingo mound may stand in this cell (the design's rule, public so generation asks the same). */
    public static boolean moundCell(Terrain t,BlockPos p) {return moundLegal(t,p);}
    static boolean moundLegal(Terrain t,BlockPos p) {
        return t.air(p)&&!t.water(p)&&t.flat(p.below())&&waterWithin(t,p,MOUND_WATER,1);
    }

    /** A swiftlet's cup: an empty cell in the dark with rock against one side, the wall it is glued to (the way it
     *  faces). */
    public static Found wallCup(Terrain t,BlockPos from,RandomSource random,Predicate<BlockPos> free) {
        return choose(t,from,random,free,8,p->wallFace(t,p)!=null,p->-horizontal(from,p)/16.0,p->wallFace(t,p));
    }
    /** The direction of the rock wall a cup at {@code p} is glued to, or null when the cell is not a legal cup cell. */
    public static Direction wallFace(Terrain t,BlockPos p) {
        if(!t.air(p)||t.sky(p)||!t.dark(p)) return null;
        Direction first=null;
        for(var d:Direction.Plane.HORIZONTAL) {
            var wall=p.relative(d);
            if(!t.loaded(wall)||!t.stone(wall)||!t.solid(wall)) continue;
            // FACING points into the support. In a three-sided niche, open the cup towards the passage.
            var front=p.relative(d.getOpposite());
            if(first==null) {
                first=d;
                if(!t.loaded(front)||!t.stone(front)||!t.solid(front)) return d;
            } else if(t.loaded(front)&&t.air(front)) return d;
        }
        return first;
    }

    /** A ptarmigan's scrape (and the duck's, and the Adelie's): an empty dry cell on grass, moss, gravel, snow, sand or
     *  bare shore rock. The old {@code onBareGround} widened for tundra. */
    public static Found ground(Terrain t,BlockPos from,RandomSource random,Predicate<BlockPos> free) {
        return choose(t,from,random,free,6,p->groundLegal(t,p),p->-horizontal(from,p)/16.0,p->null);
    }
    static boolean groundLegal(Terrain t,BlockPos p) {
        return t.air(p)&&!t.water(p)&&t.ground(p.below())&&t.solid(p.below());
    }

    /** A hollow nobody lives in, for a bird that does not cut its own (robin, hummingbird, duck): the clutch-free cavity
     *  within reach, and for the duck within {@link #DUCK_WATER} of water. */
    public static Found vacantHollow(Terrain t,BlockPos from,BirdEggs.Species species,RandomSource random,Predicate<BlockPos> free) {
        return choose(t,from,random,free,12,
                p->t.hollowVacant(p)&&(species!=BirdEggs.Species.DUCK||waterWithin(t,p,DUCK_WATER,3)),
                p->-horizontal(from,p)/16.0+(species==BirdEggs.Species.HUMMINGBIRD&&t.bloomNear(p)?BLOOM_PREFERENCE:0),p->null);
    }
    /** A hummingbird's hollow within {@link #BLOOM_REACH} of a flower in bloom scores this much over one that is not (about 48 blocks of walk: it chooses a hollow by the flowers). */
    public static final double BLOOM_PREFERENCE=3.0;
    public static final int BLOOM_REACH=16;

    // ---------------------------------------------------------------------------------------------------- the engine

    /** At most {@link #TRIES} columns tested: {@link #ANCHORS} random points inside {@link #REACH}, each scanned round
     *  with {@link Spots#scan} for {@link #PER_ANCHOR} columns. Up to eight hits, then a soft pick. */
    static List<BlockPos> gather(Terrain t,BlockPos from,int dy,RandomSource random,Predicate<BlockPos> valid) {
        var hits=new ArrayList<BlockPos>();
        for(int a=0;a<ANCHORS&&hits.size()<Spots.K_DEFAULT;a++) {
            var anchor=a==0?from:from.offset(random.nextInt(REACH*2+1)-REACH,0,random.nextInt(REACH*2+1)-REACH);
            for(var hit:Spots.scan(t,anchor,2,dy,random,valid,Spots.K_DEFAULT-hits.size(),PER_ANCHOR)) if(!hits.contains(hit)) hits.add(hit);
        }
        return hits;
    }
    private static Found choose(Terrain t,BlockPos from,RandomSource random,Predicate<BlockPos> free,int dy,
                                Predicate<BlockPos> valid,java.util.function.ToDoubleFunction<BlockPos> score,
                                java.util.function.Function<BlockPos,Direction> facing) {
        var hits=gather(t,from,dy,random,valid);
        var got=Spots.pick(random,hits,score,1.5,free);
        return got==null?null:new Found(got,facing.apply(got));
    }
    static double horizontal(BlockPos a,BlockPos b) {
        double dx=a.getX()-b.getX(),dz=a.getZ()-b.getZ();
        return Math.sqrt(dx*dx+dz*dz);
    }
    /** Water within {@code r} of the cell on its own level or the {@code below} levels under it: eight directions at
     *  each of four radii, so at most {@code 32 * (below + 1)} reads. */
    static boolean waterWithin(Terrain t,BlockPos p,int r,int below) {
        for(int step=1;step<=4;step++) {
            int d=Math.max(1,r*step/4);
            for(int dx=-1;dx<=1;dx++) for(int dz=-1;dz<=1;dz++) {
                if(dx==0&&dz==0) continue;
                var column=p.offset(dx*d,0,dz*d);
                if(!t.loaded(column)) continue;
                for(int dy=0;dy<=below;dy++) if(t.water(column.below(dy))) return true;
            }
        }
        return false;
    }

    // ---------------------------------------------------------------------------------------------- the real world

    /** The live level as {@link Terrain}. */
    public record LevelTerrain(LevelReader level) implements Terrain {
        private Spots.LevelEnv env() {return new Spots.LevelEnv(level);}
        @Override public double topY(BlockPos pos) {return env().topY(pos);}
        @Override public boolean openAt(double x,double y,double z) {return env().openAt(x,y,z);}
        @Override public boolean loaded(BlockPos pos) {return level.hasChunkAt(pos);}
        private BlockState at(BlockPos p) {return level.getBlockState(p);}
        @Override public boolean air(BlockPos p) {
            var s=at(p);
            return org.realisticworldgen.fabric.NestPlacement.open(level,p,s,false);
        }
        @Override public boolean solid(BlockPos p) {
            var s=at(p);
            return s.isFaceSturdy(level,p,Direction.UP)&&s.isFaceSturdy(level,p,Direction.DOWN)&&s.getFluidState().isEmpty();
        }
        @Override public boolean water(BlockPos p) {return at(p).getFluidState().is(net.minecraft.tags.FluidTags.WATER);}
        @Override public Bank earth(BlockPos p) {return Bank.of(at(p));}
        @Override public boolean stone(BlockPos p) {
            var s=at(p);
            return s.is(BlockTags.BASE_STONE_OVERWORLD)||s.is(BlockTags.TERRACOTTA)||s.is(Blocks.SANDSTONE)||s.is(Blocks.RED_SANDSTONE)
                    ||s.is(Blocks.CALCITE)||s.is(Blocks.DRIPSTONE_BLOCK)||s.is(Blocks.COBBLESTONE)||s.is(Blocks.BASALT)||s.is(Blocks.SMOOTH_BASALT)
                    ||s.is(MobSpawns.FIELD_MINERAL_FACES);
        }
        @Override public boolean ground(BlockPos p) {
            var s=at(p);
            return MobSpawns.shoreGround(s)||s.is(Blocks.GRASS_BLOCK)||s.is(Blocks.MOSS_BLOCK)||s.is(Blocks.SNOW_BLOCK)
                    ||s.is(Blocks.PODZOL)||s.is(Blocks.DIRT)||s.is(Blocks.COARSE_DIRT)||s.is(Blocks.ROOTED_DIRT);
        }
        @Override public boolean flat(BlockPos p) {
            var s=at(p);
            return s.is(Blocks.MUD)||s.is(Blocks.PACKED_MUD)||s.is(Blocks.CLAY)||s.is(Blocks.SAND)||s.is(Blocks.RED_SAND)||s.is(Blocks.SMOOTH_SANDSTONE)
                    ||s.is(Blocks.CALCITE)||s.is(Blocks.DIRT);
        }
        @Override public boolean dark(BlockPos p) {
            return level.getBrightness(LightLayer.SKY,p)==0&&level.getBrightness(LightLayer.BLOCK,p)<=4;
        }
        @Override public boolean sky(BlockPos p) {return level.canSeeSky(p);}
        @Override public boolean hollowVacant(BlockPos p) {
            var s=at(p);
            if(!(s.getBlock() instanceof TreeHollowBlock)) return false;
            var held=s.getValue(TreeHollowBlock.HELD);
            return held==TreeHollowBlock.Held.EMPTY||held==TreeHollowBlock.Held.NEST||held.litter();
        }
        /** A bloom flower on the surface of a 5-block grid within {@link #BLOOM_REACH} (49 columns, the surface cell and the one under it). */
        @Override public boolean bloomNear(BlockPos p) {
            if(!(level instanceof net.minecraft.server.level.ServerLevel server)) return false;
            var source=org.realisticworldgen.fabric.fauna.FlowerVisit.source(server,p);
            var m=new BlockPos.MutableBlockPos();
            for(int dx=-15;dx<=15;dx+=5) for(int dz=-15;dz<=15;dz+=5) {
                int x=p.getX()+dx,z=p.getZ()+dz;
                if(!level.hasChunkAt(m.set(x,p.getY(),z))) continue;
                int top=Heights.free(level,net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,x,z);
                for(int y=top;y>=top-1;y--) {
                    m.set(x,y,z);
                    if(source.bloom(level.getBlockState(m),m)) return true;
                }
            }
            return false;
        }
    }
}
