package org.realisticworldgen.fabric;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.PlacerGold;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RiverMargins;
import org.realisticworldgen.planet.RiverRapidBeds;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Locale;
import java.util.Set;

/** PF-W2B (design/prospecting-fauna/caddis_cases.md). Where the world lays caddis cases, and where a living one regrows.
 *
 *  <p>The cue is only a case on a bed: caddisfly larvae glue tubes from the bed's own grains. The column rule
 *  {@link #bed(PlanetModel,int,int)} is the model half (the river's own water, a reach no slacker than
 *  {@link RiverMargins#SLACK_GRADE}, not a boulder cover) and reads no gold term; the block half is read off the chunk
 *  ({@link #place}): water one to two blocks deep, a host bed block (plain sand, plain gravel or black sand, never a gilded one), a
 *  surface under open sky. About one column in {@value #ODDS} on such a bed, by a pure hash of the seed and the column
 *  ({@link #belongs}), so a chunk lays the same cases in any order of chunks.
 *
 *  <p>Nothing here reads the pan: the flecked item and its gold rule are PF-W2G, which waits on PS-2. */
final class CaddisContent {
    private CaddisContent() {}

    /** The three host beds, one block tile each. */
    enum Bed implements StringRepresentable {
        SAND,GRAVEL,BLACK_SAND;
        @Override public String getSerializedName() {return name().toLowerCase(Locale.ROOT);}
    }

    /** About one column in this many on a qualifying bed ([p]: unmeasured). */
    static final int ODDS=12;
    static final double DENSITY=1.0/ODDS;
    /** Cases laid by one chunk's pass at most. */
    static final int CAP=24;
    private static final long SALT_COLUMN=0xCADD15A5EL,SALT_COUNT=0xCADD15C0L;
    /** Cumulative weights of 1 to 4 tubes: 50/25/15/10, as the pebbles. */
    private static final int[] COUNT_TO={50,75,90,100};
    /** The river biomes a case may lie in (the page's habitat list). */
    static final Set<ResourceKey<Biome>> RIVERS=Set.of(Biomes.RIVER,named("clear_river"),named("muddy_river"),named("blackwater_river"),named("meltwater_river"));
    private static ResourceKey<Biome> named(String path) {
        return ResourceKey.create(Registries.BIOME,Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path));
    }

    /** The look a bed block gives a case: plain sand, plain gravel (vanilla's or the mod's) or the mod's black sand; null for any other
     *  block, a gilded bed included (a case on gilded ground would mark it). */
    static Bed bedOf(BlockState s) {
        if(s.is(Blocks.SAND)) return Bed.SAND;
        if(s.is(WorldgenContent.BLACK_SAND)) return Bed.BLACK_SAND;
        if(s.is(Blocks.GRAVEL)||s.is(RockContent.GRAVELS_TAG)) return Bed.GRAVEL;
        return null;
    }

    /** The column hash: whether the worldgen says a case belongs on this column. A pure function of seed, x and z (no height, no model). */
    static boolean belongs(long seed,int x,int z) {return roll(seed,x,z)<DENSITY;}
    static double roll(long seed,int x,int z) {return DecoDecoration.roll(seed,SALT_COLUMN,x,0,z);}
    /** 1 to 4 tubes by 50/25/15/10, from the column's hash. */
    static int count(long seed,int x,int z) {
        int pick=(int)(DecoDecoration.roll(seed,SALT_COUNT,x,0,z)*100);
        for(int i=0;i<COUNT_TO.length;i++) if(pick<COUNT_TO[i]) return i+1;
        return COUNT_TO.length;
    }

    /** The model half of the column rule: the river's own water, a reach at least as steep as {@link RiverMargins#SLACK_GRADE}, and
     *  no boulder cover. Reads no gold. */
    static boolean bed(PlanetModel model,int x,int z) {
        var s=model.column(x,z);
        if(!PlacerGold.wet(model,s)) return false;
        if(RiverMargins.reach(model,x,z).gradient()<RiverMargins.SLACK_GRADE) return false;
        return RiverRapidBeds.at(model,x,z,s).kind()!=RiverRapidBeds.Kind.BOULDER;
    }

    /** PF-CENSUS: the three clauses of {@link #bed} each on its own (the river's water, a reach no slacker than the grade, no boulder cover); their
     *  conjunction is the rule ({@code PfHabitatClausesTests}). */
    static final String[] CLAUSE_NAMES={"riverWater","gradient","notBoulder"};
    static boolean[] bedClauses(PlanetModel model,int x,int z) {
        var s=model.column(x,z);
        boolean wet=PlacerGold.wet(model,s);
        var reach=wet?RiverMargins.reach(model,x,z):null;
        boolean gradient=reach!=null&&reach.gradient()>=RiverMargins.SLACK_GRADE;
        return new boolean[]{wet,gradient,wet&&RiverRapidBeds.at(model,x,z,s).kind()!=RiverRapidBeds.Kind.BOULDER};
    }

    static boolean river(ResourceKey<Biome> biome) {return biome!=null&&RIVERS.contains(biome);}

    private record Cand(double key,int x,int y,int z,Bed bed) {}
    private static final Comparator<Cand> ORDER=Comparator.comparingDouble(Cand::key).thenComparingInt(Cand::x).thenComparingInt(Cand::z);

    /** The worldgen pass for one chunk: every column the hash names, in the river biomes, on a host bed under one or two blocks of open
     *  surface water, where the model says the reach qualifies. The hash is read first, so about eleven columns in twelve are
     *  rejected before any block or model read. When more than {@link #CAP} qualify the lowest rolls stay. */
    static void place(DecoGround g,DecoSite site,int minX,int minZ) {
        long seed=site.seed();
        var found=new ArrayList<Cand>();
        for(int z=minZ;z<minZ+16;z++) for(int x=minX;x<minX+16;x++) {
            double roll=roll(seed,x,z);
            if(roll>=DENSITY) continue;
            int top=g.top(x,z),floor=g.floor(x,z),depth=top-floor;
            if(depth<1||depth>2||floor<=g.minY()+1||top>=g.maxY()-3||g.canopied(x,z)) continue;
            var topCell=g.get(x,top,z);
            if(!topCell.is(Blocks.WATER)||!topCell.getFluidState().isSource()||!g.get(x,top+1,z).isAir()) continue;
            var bed=bedOf(g.get(x,floor,z));
            if(bed==null||!river(site.biome(x,z))||!site.caddisBed(x,z)) continue;
            found.add(new Cand(roll,x,floor+1,z,bed));
        }
        found.sort(ORDER);
        var budget=new DecoDecoration.Budget(CAP);
        for(var c:found) {
            if(budget.left()<=0) break;
            var state=DecoContent.Deco.CADDIS_CASE.defaultBlockState().setValue(CaddisBlock.BED,c.bed)
                    .setValue(CaddisBlock.TUBES,count(seed,c.x,c.z));
            if(DecoDecoration.layOn(g,c.x,c.y,c.z,state,true,c.x,c.y-1,c.z,s->bedOf(s)!=null)) budget.take();
        }
    }

    // ---------------------------------------------------------------- regrow

    /** The blocks a regrow reads, a live level's or a test's. No planet model: regrow is local checks and the column hash only. */
    interface Cells {
        BlockState get(int x,int y,int z);
        /** Whether nothing blocks the sky at the cell. */
        boolean sky(int x,int y,int z);
    }
    record Cell(int x,int y,int z,Bed bed) {}

    /** The cell a new case may take in the column {@code (x,z)}, within one block of {@code y} (the living case's own height), or null.
     *  The column must be named by {@link #belongs}; the cell is a water source with a host bed under it, at most two water blocks
     *  deep, with air over the water and open sky over that. */
    static Cell regrowCell(Cells cells,long seed,int x,int y,int z) {
        if(!belongs(seed,x,z)) return null;
        for(int cy:new int[]{y,y-1,y+1}) {
            var cell=cells.get(x,cy,z);
            if(!cell.is(Blocks.WATER)||!cell.getFluidState().isSource()) continue;
            var bed=bedOf(cells.get(x,cy-1,z));
            if(bed==null) continue;
            int top=cy;
            if(cells.get(x,cy+1,z).is(Blocks.WATER)) top=cy+1;
            if(!cells.get(x,top+1,z).isAir()||!cells.sky(x,top+1,z)) continue;
            return new Cell(x,cy,z,bed);
        }
        return null;
    }
}
