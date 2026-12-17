package org.realisticworldgen.fabric.fauna;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.fabric.bird.BirdSeason;
import org.realisticworldgen.fabric.mob.MobSpawns;
import org.realisticworldgen.fabric.mob.Spots;
import org.realisticworldgen.fabric.season.SeasonService;
import org.realisticworldgen.planet.season.FlowerPhenology;
import org.realisticworldgen.planet.season.SeasonLocal;

import java.util.UUID;
import java.util.function.Predicate;

/** SF2-16 (2.10). THE HUMMINGBIRD'S ROUND OF FLOWERS, as pure rules over {@link Spots.Env}, so they are tested without a world.
 *
 *  <ul>
 *  <li><b>Only a flower in BLOOM</b> ({@link #bloom}): the display state of {@link FlowerPhenology} read from the published season
 *      field's cell for the place ({@link #source}), the one the client draws the flower from, so a bird never sips at a bud, a seed
 *      head or a dormant rosette. Where no field is published (a level without a planet, the field not ready), or the block is a
 *      flower the phenology table does not list, the bloom is the breeding season ({@link BirdSeason#breeding} above .12).</li>
 *  <li><b>Never the same flower twice in {@link #FORGET} ticks</b> ({@link Memory}: six entries, the oldest forgotten first).</li>
 *  <li><b>Loose</b>: the flower is picked through {@link Spots#choose} (scan, softmax, CLAIM with capacity one), so a few birds
 *      started on one block go to different flowers, and the point it hovers at is jittered round the flower's head.</li>
 *  <li><b>Torpor</b> ({@link #torpid}): at night, perched, it goes still and fluffed until dawn.</li>
 *  </ul> */
public final class FlowerVisit {
    private FlowerVisit() {}

    /** A flower within 8 (and 4 up or down), looked for every 20 ticks; the next flower within 4 of the last. */
    public static final int SCAN_R=8,SCAN_DY=4,SCAN_EVERY=20,NEXT_R=4;
    /** The six flowers remembered and how long one is not visited again. */
    public static final int MEMORY=6,FORGET=600;
    /** A hover at one flower lasts this long (ticks); a bout is this many flowers, then a rest on a perch. */
    public static final int HOVER_LEAST=40,HOVER_MOST=80,BOUT_LEAST=3,BOUT_MOST=6,REST_LEAST=100,REST_MOST=300;
    /** A dart that has not arrived in this many ticks is given up. */
    public static final int GIVE_UP=140;
    /** Speed of a dart between flowers, blocks a tick (a hold is {@link Hover#MAX_SPEED}). */
    public static final double DART=.22;
    /** The claim a flower is held under: one bird at a flower. */
    public static final byte CLAIM=(byte)'N';
    /** The night in which a perched hummingbird is torpid: dusk to just before dawn (the day clock). */
    public static final long NIGHT_FROM=13000,DAWN=23000;

    // ---------------------------------------------------------------- the memory

    /** The last {@value #MEMORY} flowers visited and when. */
    public static final class Memory {
        private final BlockPos[] cells=new BlockPos[MEMORY];
        private final long[] when=new long[MEMORY];
        private int next;

        /** Whether {@code cell} was visited within the last {@link #FORGET} ticks. */
        public boolean seen(BlockPos cell,long now) {
            for(int i=0;i<MEMORY;i++) if(cells[i]!=null&&cells[i].equals(cell)&&now-when[i]<FORGET) return true;
            return false;
        }
        /** Remembers a visit, over the oldest entry. */
        public void add(BlockPos cell,long now) {
            for(int i=0;i<MEMORY;i++) if(cell.equals(cells[i])) {when[i]=now;return;}
            cells[next]=cell.immutable();when[next]=now;next=(next+1)%MEMORY;
        }
        public int size(long now) {
            int n=0;
            for(int i=0;i<MEMORY;i++) if(cells[i]!=null&&now-when[i]<FORGET) n++;
            return n;
        }
    }

    // ---------------------------------------------------------------- the time

    /** The dark hours of the day clock. */
    public static boolean night(long clock) {long t=Math.floorMod(clock,24000L);return t>=NIGHT_FROM&&t<DAWN;}
    /** Torpor: night, on a perch, and not at a flower. */
    public static boolean torpid(long clock,boolean perched,boolean hovering) {return perched&&!hovering&&night(clock);}
    /** Ticks from {@code clock} to dawn, for a bird settling at night (at least 20). */
    public static int untilDawn(long clock) {return (int)Math.max(20,DAWN-Math.floorMod(clock,24000L));}

    // ---------------------------------------------------------------- bloom

    /** The flower of a table row, in BLOOM at the local state. */
    public static boolean bloom(FlowerPhenology.Flower flower,SeasonLocal.Local local,double hash) {
        return FlowerPhenology.state(flower,local,hash)==FlowerPhenology.State.BLOOM;
    }
    /** What counts as a flower to sip at: a flower block (not the leaves some flowering shrubs carry). */
    public static boolean isFlower(BlockState state) {return state.is(BlockTags.FLOWERS)&&!state.is(BlockTags.LEAVES);}

    /** Whether the flower block at a position is in BLOOM now. */
    @FunctionalInterface public interface Source {boolean bloom(BlockState state,BlockPos pos);}

    /** The bloom read for the place {@code at}: the published season field's cell, read once, then each flower is its own hash. */
    public static Source source(ServerLevel level,BlockPos at) {
        var local=localAt(level,at);
        boolean season=BirdSeason.breeding(level,at)>.12F;
        return (state,pos)->{
            if(!isFlower(state)) return false;
            var flower=FlowerPhenology.ofBlockId(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString());
            if(flower==null||local==null) return season;
            return bloom(flower,local,FlowerPhenology.hash(pos.getX(),pos.getY(),pos.getZ()));
        };
    }

    /** The season field's local state for the cell of a block, or null where none is published. */
    public static SeasonLocal.Local localAt(ServerLevel level,BlockPos at) {
        var model=MobSpawns.planet(level);
        if(model==null||!SeasonService.ready(level)) return null;
        var published=SeasonService.published(level);
        if(published==null||published.landIndexOfCell()==null||published.field()==null) return null;
        int cell=model.grid.cellAt(at.getX()+.5,at.getZ()+.5);
        if(cell<0||cell>=published.landIndexOfCell().length) return null;
        int li=published.landIndexOfCell()[cell];
        var f=published.field();
        if(li<0||li>=f.size()||!Double.isFinite(f.tau(li))) return null;
        return new SeasonLocal.Local(f.s(li),f.tau(li),f.tWeek(li),f.wetRatio(li),f.anthCell(li),f.nip(li)>0,f.frost(li)>SeasonLocal.FROST_BIT,
                f.flushed(li),f.frostKilled(li),false,false,f.mode(li));
    }

    // ---------------------------------------------------------------- choosing

    /** A flower to visit near {@code from}: a bloom flower within {@code r}, not in the memory, that nobody holds; claimed for {@code who}. */
    public static BlockPos choose(Spots.Env env,Spots.Claims claims,UUID who,BlockPos from,int r,int dy,RandomSource random,
                                  Predicate<BlockPos> bloomFlower,Memory memory,long now) {
        return Spots.choose(env,claims,CLAIM,1,who,from,r,dy,random,
                cell->bloomFlower.test(cell)&&!memory.seen(cell,now),
                cell->-Math.sqrt(horizontal2(from,cell))/4.0,1.0,now);
    }
    private static double horizontal2(BlockPos a,BlockPos b) {
        double dx=a.getX()-b.getX(),dz=a.getZ()-b.getZ();
        return dx*dx+dz*dz;
    }

    /** The point it hovers at: beside the head of the flower, within .3, .45 to .6 over its cell's base. */
    public static Vec3 hoverPoint(BlockPos flower,RandomSource random) {
        return new Vec3(flower.getX()+.5+(random.nextDouble()*2-1)*.3,flower.getY()+.45+random.nextDouble()*.15,
                flower.getZ()+.5+(random.nextDouble()*2-1)*.3);
    }
}
