package org.realisticworldgen.fabric.bird;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.fabric.bird.BirdBurrowBlock.Bank;
import org.realisticworldgen.fabric.bird.BirdEggs.Species;
import org.realisticworldgen.fabric.wood.HollowTable;
import org.realisticworldgen.fabric.wood.TreeHollowBlock.Held;
import org.realisticworldgen.fabric.wood.Wood;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.IntBinaryOperator;
import java.util.function.Predicate;

/** BN-13. NESTS THE WORLD IS MADE WITH: swiftlet cups on the walls of karst caves, kingfisher burrows in river cut
 *  banks, flamingo mounds on soda and natron flats -- and the census of what generation puts in the hollows.
 *
 *  Everything here is PURE: it reads a {@link NestSites.Terrain}, a column-height function and a few predicates, draws
 *  from the random it is given, and returns {@link Placed} blocks. The decoration pass ({@code BirdNestDecoration})
 *  feeds it a chunk and writes what it returns; the tests and the census feed it a synthetic world. Nothing is
 *  spawned: a generated clutch hatches on its own block's random tick ({@link EggClock}) with no parent.
 *
 *  <h2>Rules (the same ones the birds' own site finders use, {@link NestSites})</h2>
 *  <ul><li>CUP: an empty cell in the dark with stone against one side, the wall it is glued to ({@link NestSites#wallFace}),
 *  with at least {@link #ROOF} blocks of rock over its column. A roost is 4 to 12 cups within a few blocks of each other
 *  (none touching), each with 0 to 2 eggs.</li>
 *  <li>BURROW: an earth cell in a vertical bank, flanked, roofed and backed by solid ground, air in front, water two or
 *  more blocks under the mouth ({@link NestSites#bankFace}), beside RIVER water. About one in three has eggs.</li>
 *  <li>MOUND: a dry cell on mud, clay, sand or a salt flat with wading water within four blocks
 *  ({@link NestSites#moundCell}), in a colony of 3 to 8, none touching.</li></ul>
 *
 *  Every cell is at least one block inside the chunk (two for a mound), so every neighbour read stays in the chunk's
 *  own sixteen columns plus a short reach, and every write is inside the chunk. */
public final class NestGen {
    private NestGen() {}

    /** One block to write. */
    public record Placed(BlockPos pos,BlockState state) {}

    /** The rock over a cup's column at least: a swiftlet roosts in the dark, not under a skylight. */
    public static final int ROOF=6;
    /** A roost is this many cups at least and at most, within {@link #ROOST_RADIUS} of its anchor. */
    public static final int CUPS_LEAST=4,CUPS_MOST=12,ROOST_RADIUS=6;
    /** The chance a chunk with room for a roost has one; the chance a burrow chunk has a burrow, and a second; the
     *  chance a flat chunk has a colony. */
    public static final double P_ROOST=.5,P_BURROW=.35,P_BURROW_TWO=.1,P_COLONY=.5;
    /** The chance a generated kingfisher burrow holds a clutch, and of a flamingo mound. */
    public static final double P_BURROW_EGGS=1.0/3,P_MOUND_EGGS=.5;
    /** Burrows of one chunk are at least this far apart. */
    public static final int BURROW_APART=6;
    /** A flamingo colony: 3 to 8 mounds within this radius of its anchor, none touching. */
    public static final int MOUNDS_LEAST=3,MOUNDS_MOST=8,COLONY_RADIUS=5;

    /** Whether a cell is one block or more inside the chunk (local 1..14); {@code margin} widens that. */
    static boolean inside(int minX,int minZ,int x,int z,int margin) {
        int lx=x-minX,lz=z-minZ;
        return lx>=margin&&lx<=15-margin&&lz>=margin&&lz<=15-margin;
    }

    // ---------------------------------------------------------------------------------------------- swiftlet cups

    /** The roost of a chunk, or nothing. {@code top(x,z)} is the topmost counted block of the column. */
    public static List<Placed> cups(NestSites.Terrain t,int minX,int minZ,int minY,IntBinaryOperator top,RandomSource random,Predicate<Species> exists) {
        record Cell(BlockPos pos,Direction wall) {}
        var cells=new ArrayList<Cell>();
        for(int lz=1;lz<=14;lz++) for(int lx=1;lx<=14;lx++) {
            int x=minX+lx,z=minZ+lz,ceiling=top.applyAsInt(x,z)-ROOF;
            for(int y=minY;y<=ceiling;y++) {
                var p=new BlockPos(x,y,z);
                var wall=NestSites.wallFace(t,p);
                if(wall!=null&&t.air(p.below())) cells.add(new Cell(p,wall));
            }
        }
        if(cells.size()<CUPS_LEAST) return List.of();
        // The draws are spent in a fixed order whatever the chunk holds.
        double roll=random.nextDouble();
        int want=CUPS_LEAST+random.nextInt(CUPS_MOST-CUPS_LEAST+1);
        if(roll>=P_ROOST) return List.of();
        for(int attempt=0;attempt<3;attempt++) {
            var anchor=cells.get(random.nextInt(cells.size())).pos();
            var near=new ArrayList<Cell>();
            for(var c:cells) if(Math.abs(c.pos().getX()-anchor.getX())<=ROOST_RADIUS&&Math.abs(c.pos().getZ()-anchor.getZ())<=ROOST_RADIUS
                    &&Math.abs(c.pos().getY()-anchor.getY())<=ROOST_RADIUS) near.add(c);
            Collections.shuffle(near,new java.util.Random(random.nextLong()));
            var picked=new ArrayList<Cell>();
            for(var c:near) {
                if(picked.size()>=want) break;
                boolean touches=false;
                for(var q:picked) if(chebyshev(q.pos(),c.pos())<2) {touches=true;break;}
                if(!touches) picked.add(c);
            }
            if(picked.size()<CUPS_LEAST) continue;
            var out=new ArrayList<Placed>();
            for(var c:picked) out.add(new Placed(c.pos(),cup(c.wall(),random,exists)));
            return out;
        }
        return List.of();
    }
    /** One finished cup glued to {@code wall}, holding 0, 1 or 2 eggs (.25, .35, .4), and none unless the swiftlet's own type exists
     *  (a nestling with no bird to fledge into would otherwise hold or vanish: the same rule as the burrows and mounds). */
    public static BlockState cup(Direction wall,RandomSource random,Predicate<Species> exists) {
        double r=random.nextDouble();
        int eggs=!exists.test(Species.CAVE_SWIFTLET)?0:r<.25?0:r<.6?1:2;
        return BirdContent.WALL_NEST.defaultBlockState().setValue(WallNestBlock.FACING,wall).setValue(WallNestBlock.EGGS,eggs)
                .setValue(WallNestBlock.BUILT,BirdNestBlock.STAGES).setValue(WallNestBlock.HATCH,0);
    }

    // ---------------------------------------------------------------------------------------------- bank burrows

    /** Kingfisher burrows of a chunk: none, one, or two. {@code river(x,z)} says the water column is a river's. */
    public static List<Placed> burrows(NestSites.Terrain t,int minX,int minZ,IntBinaryOperator top,java.util.function.BiPredicate<Integer,Integer> river,
                                       RandomSource random,Predicate<Species> exists) {
        record Cell(BlockPos pos,Direction mouth,Bank bank) {}
        var cells=new ArrayList<Cell>();
        var seen=new HashSet<BlockPos>();
        for(int lz=1;lz<=14;lz++) for(int lx=1;lx<=14;lx++) {
            int x=minX+lx,z=minZ+lz,surface=top.applyAsInt(x,z);
            if(!t.water(new BlockPos(x,surface,z))||!river.test(x,z)) continue;
            for(var d:Direction.Plane.HORIZONTAL) {
                int bx=x+d.getStepX(),bz=z+d.getStepZ();
                if(!inside(minX,minZ,bx,bz,1)) continue;
                for(int y=surface+2;y<top.applyAsInt(bx,bz);y++) {
                    var p=new BlockPos(bx,y,bz);
                    var mouth=NestSites.bankFace(t,p);
                    var bank=t.earth(p);
                    if(mouth!=null&&bank!=null&&seen.add(p)) cells.add(new Cell(p,mouth,bank));
                }
            }
        }
        if(cells.isEmpty()) return List.of();
        double roll=random.nextDouble(),second=random.nextDouble();
        if(roll>=P_BURROW) return List.of();
        var out=new ArrayList<Placed>();
        var first=cells.get(random.nextInt(cells.size()));
        out.add(new Placed(first.pos(),burrow(first.bank(),first.mouth(),random,exists)));
        if(second<P_BURROW_TWO) {
            var apart=new ArrayList<Cell>();
            for(var c:cells) if(horizontal(c.pos(),first.pos())>=BURROW_APART) apart.add(c);
            if(!apart.isEmpty()) {
                var c=apart.get(random.nextInt(apart.size()));
                out.add(new Placed(c.pos(),burrow(c.bank(),c.mouth(),random,exists)));
            }
        }
        return out;
    }
    /** A kingfisher burrow dug in this earth: one in three holds 3 or 4 eggs, when the kingfisher's chick type exists. */
    public static BlockState burrow(Bank bank,Direction mouth,RandomSource random,Predicate<Species> exists) {
        var state=BirdBurrowBlock.carved(bank.block().defaultBlockState(),mouth,Species.KINGFISHER);
        boolean eggs=random.nextDouble()<P_BURROW_EGGS;
        int n=3+random.nextInt(2);
        return eggs&&exists.test(Species.KINGFISHER)?state.setValue(BirdBurrowBlock.EGGS,n):state;
    }

    // ---------------------------------------------------------------------------------------------- flamingo mounds

    /** A flamingo colony on a flat of this chunk, or nothing. {@code brine(x,z)} says the column is a soda or natron flat. */
    public static List<Placed> mounds(NestSites.Terrain t,int minX,int minZ,IntBinaryOperator top,java.util.function.BiPredicate<Integer,Integer> brine,
                                      RandomSource random,Predicate<Species> exists) {
        var cells=new ArrayList<BlockPos>();
        for(int lz=2;lz<=13;lz++) for(int lx=2;lx<=13;lx++) {
            int x=minX+lx,z=minZ+lz;
            if(!brine.test(x,z)) continue;
            var p=new BlockPos(x,top.applyAsInt(x,z)+1,z);
            if(NestSites.moundCell(t,p)) cells.add(p);
        }
        if(cells.size()<MOUNDS_LEAST) return List.of();
        double roll=random.nextDouble();
        int want=MOUNDS_LEAST+random.nextInt(MOUNDS_MOST-MOUNDS_LEAST+1);
        if(roll>=P_COLONY) return List.of();
        var anchor=cells.get(random.nextInt(cells.size()));
        var near=new ArrayList<BlockPos>();
        for(var c:cells) if(horizontal(c,anchor)<=COLONY_RADIUS) near.add(c);
        Collections.shuffle(near,new java.util.Random(random.nextLong()));
        var picked=new ArrayList<BlockPos>();
        for(var c:near) {
            if(picked.size()>=want) break;
            boolean touches=false;
            for(var q:picked) if(Math.max(Math.abs(q.getX()-c.getX()),Math.abs(q.getZ()-c.getZ()))<2) {touches=true;break;}
            if(!touches) picked.add(c);
        }
        if(picked.size()<MOUNDS_LEAST) return List.of();
        var out=new ArrayList<Placed>();
        for(var c:picked) out.add(new Placed(c,mound(random,exists)));
        return out;
    }
    /** One finished flamingo mound; half hold the colony's single egg when the flamingo's chick type exists. */
    public static BlockState mound(RandomSource random,Predicate<Species> exists) {
        boolean egg=random.nextDouble()<P_MOUND_EGGS&&exists.test(Species.FLAMINGO);
        return BirdContent.BIRD_NEST.defaultBlockState().setValue(BirdNestBlock.KIND,BirdNestBlock.Kind.MOUND)
                .setValue(BirdNestBlock.EGGS,egg?1:0).setValue(BirdNestBlock.BUILT,BirdNestBlock.STAGES)
                .setValue(BirdNestBlock.SPECIES,Species.FLAMINGO).setValue(BirdNestBlock.HATCH,0);
    }

    static int chebyshev(BlockPos a,BlockPos b) {
        return Math.max(Math.abs(a.getX()-b.getX()),Math.max(Math.abs(a.getY()-b.getY()),Math.abs(a.getZ()-b.getZ())));
    }
    static double horizontal(BlockPos a,BlockPos b) {return Math.hypot(a.getX()-b.getX(),a.getZ()-b.getZ());}

    // ---------------------------------------------------------------------------------------------- the census

    /** What the census counts of one species: the clutches generation lays, their eggs, and what each clutch's own clock
     *  does with no parent near (the worst case): stages cracked, clutches hatched, clutches stuck waiting for a chick
     *  type, clutches that failed, and chicks born. */
    public static final class Tally {
        public long clutches,eggs,cracks,hatches,stuck,fails,chicks;
        @Override public String toString() {
            return String.format(java.util.Locale.ROOT,"clutches=%d eggs=%d cracks=%d hatches=%d fails=%d stuck=%d chicks=%d",
                    clutches,eggs,cracks,hatches,fails,stuck,chicks);
        }
    }
    /** The census line for one climate sample: every woven or chip clutch of {@code hollows} generated hollows, by species. */
    public static Map<Species,Tally> hollowCensus(int band,boolean nearWater,Predicate<Species> exists,int hollows,long seed) {
        var random=RandomSource.create(seed);
        var wood=switch(band) {case 1->Wood.SPRUCE;case 3->Wood.ACACIA;case 4->Wood.JUNGLE;default->Wood.OAK;};
        var out=new EnumMap<Species,Tally>(Species.class);
        for(int i=0;i<hollows;i++) {
            boolean high=i%5==0;
            var held=HollowTable.pick(random,new HollowTable.Where(wood,band<=3,high,.6));
            if(held.eggs()<=0) continue;
            var species=HollowTable.clutchSpecies(held,band,nearWater,exists);
            held=HollowTable.sized(held,species);
            run(out.computeIfAbsent(species,k->new Tally()),species,held.eggs(),exists,random);
        }
        return out;
    }
    /** One clutch's clock, run in random ticks (3 a 4096 game ticks, about 17.6 a day) for up to 60 days with no parent. */
    public static void run(Tally tally,Species species,int eggs,Predicate<Species> exists,RandomSource random) {
        tally.clutches++;tally.eggs+=eggs;
        var site=new FakeSite(species,eggs);
        var env=new FakeEnv(random,exists);
        for(int tick=0;tick<1100;tick++) {
            var result=EggClock.tick(env,site);
            switch(result) {
                case CRACKED->tally.cracks++;
                case HATCHED->{tally.hatches++;tally.chicks+=env.born;return;}
                case FAILED->{tally.fails++;return;}
                case STUCK->{tally.stuck++;return;}
                case NESTLINGS_BORN,FLEDGED->{tally.hatches++;tally.chicks+=eggs;return;}
                default->{}
            }
        }
    }
    /** The one-line census: nests, eggs, cracks, hatches, fails and chicks, per species. */
    public static String line(String label,Map<Species,Tally> census) {
        var sb=new StringBuilder("CENSUS ").append(label).append(':');
        for(var e:census.entrySet()) sb.append(" [").append(e.getKey().getSerializedName()).append(' ').append(e.getValue()).append(']');
        if(census.isEmpty()) sb.append(" none");
        return sb.toString();
    }

    private static final class FakeSite implements EggClock.Site {
        final Species species;final int eggs;int hatch;
        FakeSite(Species species,int eggs) {this.species=species;this.eggs=eggs;}
        @Override public Species species() {return species;}
        @Override public BirdNestBlock.Kind kind() {return BirdNestBlock.Kind.HOLLOW;}
        @Override public int eggs() {return eggs;}
        @Override public int hatch() {return hatch;}
        @Override public void setHatch(int hatch) {this.hatch=hatch;}
        @Override public void empty() {}
        @Override public Vec3 chickSpot(int index,RandomSource random) {return new Vec3(random.nextDouble()*.3,0,random.nextDouble()*.3);}
        @Override public double apart() {return 0;}
    }
    private static final class FakeEnv implements EggClock.Env {
        final RandomSource random;final Predicate<Species> exists;int born;
        FakeEnv(RandomSource random,Predicate<Species> exists) {this.random=random;this.exists=exists;}
        @Override public double roll() {return random.nextDouble();}
        @Override public boolean parentNear() {return false;}
        @Override public boolean typeExists(Species species) {return exists.test(species);}
        @Override public int countNear(Species species) {return 0;}
        @Override public boolean spawnChick(Species species,Vec3 at,int index,int age) {born++;return true;}
        @Override public void cracked(Species species,int hatch) {}
        @Override public void hatchSound(Species species) {}
        @Override public void shellBurst(Species species,Vec3 at) {}
        @Override public void fledge(Species species,int n) {}
        @Override public RandomSource random() {return random;}
    }

    // ---------------------------------------------------------------------------------------------- a synthetic world

    /** The materials of the synthetic worlds. */
    public enum B {AIR,STONE,DIRT,SAND,MUD,GRASS,WATER}

    /** A world made of a function from a position to a material: the terrain the tests, the census and the pictures place
     *  nests in, with no Minecraft world behind it. Light is "a roof over the column": no sky means dark. */
    public static final class Synthetic implements NestSites.Terrain {
        public final Function<BlockPos,B> fn;
        public Synthetic(Function<BlockPos,B> fn) {this.fn=fn;}
        public B at(BlockPos p) {return fn.apply(p);}
        /** The topmost counted block of a column (water counts), or -1. */
        public int top(int x,int z) {
            for(int y=120;y>=0;y--) if(at(new BlockPos(x,y,z))!=B.AIR) return y;
            return -1;
        }
        @Override public double topY(BlockPos pos) {return pos.getY()+1;}
        @Override public boolean openAt(double x,double y,double z) {return air(BlockPos.containing(x,y,z));}
        @Override public boolean air(BlockPos p) {return at(p)==B.AIR;}
        @Override public boolean solid(BlockPos p) {var b=at(p);return b!=B.AIR&&b!=B.WATER;}
        @Override public boolean water(BlockPos p) {return at(p)==B.WATER;}
        @Override public Bank earth(BlockPos p) {
            return switch(at(p)) {case DIRT->Bank.DIRT;case SAND->Bank.SAND;case MUD->Bank.MUD;default->null;};
        }
        @Override public boolean stone(BlockPos p) {return at(p)==B.STONE;}
        @Override public boolean ground(BlockPos p) {return switch(at(p)) {case GRASS,SAND,DIRT->true;default->false;};}
        @Override public boolean flat(BlockPos p) {return switch(at(p)) {case MUD,SAND->true;default->false;};}
        @Override public boolean sky(BlockPos p) {return p.getY()>top(p.getX(),p.getZ());}
        @Override public boolean dark(BlockPos p) {return p.getY()<=top(p.getX(),p.getZ())-ROOF;}
        @Override public boolean hollowVacant(BlockPos p) {return false;}
    }
    /** A karst cave: a chamber (x,z 3..12, y 20..45) under 35 blocks of rock, a skylight shaft (x,z 7..9) open to the sky
     *  from the chamber's roof, and a stone floor. Surface y 80. */
    public static B karst(BlockPos p) {
        int x=p.getX(),y=p.getY(),z=p.getZ();
        if(y>80) return B.AIR;
        boolean shaft=x>=7&&x<=9&&z>=7&&z<=9&&y>=46;
        if(shaft) return B.AIR;
        boolean chamber=x>=3&&x<=12&&z>=3&&z<=12&&y>=20&&y<=45;
        return chamber?B.AIR:B.STONE;
    }
    /** A river and its cut bank: water to y 60 for x<=7, a dirt cliff for x>=8 up to y 68, stone under y 56. */
    public static B bank(BlockPos p) {
        int x=p.getX(),y=p.getY();
        if(y<56) return B.STONE;
        if(x<=7) return y<=60?B.WATER:B.AIR;
        return y<=68?B.DIRT:B.AIR;
    }
    /** A brine flat: water to y 62 for x<=6, then mud and sand flats (surface y 62) to x 12 and grass beyond (surface 62). */
    public static B flat(BlockPos p) {
        int x=p.getX(),y=p.getY();
        if(y<58) return B.STONE;
        if(x<=6) return y<=62?B.WATER:B.AIR;
        if(y==62) return x<=12?(x%2==0?B.MUD:B.SAND):B.GRASS;
        return y<62?B.STONE:B.AIR;
    }
}
