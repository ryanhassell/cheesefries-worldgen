package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponentGetter;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.realisticworldgen.planet.Noise;

import java.util.function.Predicate;

/** TM-5, TERMITE-OVERHAUL 3A.2. WHAT HOLDS THE COUNT: three termites, as a number. A termite in the nest is not a saved mob, so
 *  this is a few bytes and no ticker: the nest does nothing until something asks, and the pass that releases bodies finds
 *  nests by looking at loaded chunks (TM-M1), so there is no index to go stale and no load or unload hook to prove.
 *
 *  <ul>
 *  <li>{@code workers} 0 to {@link #MAX} (saved): how many are alive, in or out. Generated as {@link #MAX}. Clamped to the
 *      range on load; a missing field reads {@link #MAX}.</li>
 *  <li>{@code since} (saved, game time): when the refill clock last started. Generated as 0, which a full nest never reads.</li>
 *  <li>{@code nextOut} (NOT saved, game time): no release before this. A reload forgets it, which only means an early release.</li>
 *  </ul>
 *
 *  REFILL IS LAZY AND A READ WRITES NOTHING. {@code min(MAX, workers + (now - since) / REFILL)}, computed when asked, so a pass
 *  over nests never dirties a chunk: only a kill ({@link #kill}) and a placing ({@link #placedFromItem}) call
 *  {@code setChanged}. {@code now - since} is clamped at 0, so a future {@code since} reads no refill and never a negative one.
 *
 *  THE ITEM. Silk touch carries the count in its own data component ({@link #WORKERS}), by Lodging's route
 *  ({@code collectImplicitComponents}, {@code applyImplicitComponents}, the loot table's {@code copy_components}), not in the
 *  block entity data, so it needs no operator check. The count is read through the refill at pickup, and {@code since} restarts
 *  at placing, so a nest carried to another world starts no future clock. */
public final class TermiteNestBlockEntity extends BlockEntity {
    /** Three: vanilla's own {@code BeehiveBlockEntity.MAX_OCCUPANTS}. */
    public static final int MAX=3;
    /** Ticks for one worker to come back: half a game day, so empty to full in a game day and a half. */
    public static final long REFILL=12000;
    /** The item's component: how many termites the carried nest holds. */
    public static final DataComponentType<Integer> WORKERS=DataComponentType.<Integer>builder()
            .persistent(com.mojang.serialization.Codec.INT).cacheEncoding().build();
    public static final String WORKERS_NAME="termite_workers";

    private int workers=MAX;
    private long since=0;
    private long nextOut=0;
    /** How many times {@code setChanged} was called, for the tests ("a read writes nothing"). */
    int writes;
    /** How many times {@code setChanged} was called (tests in other packages). */
    public int writes() {return writes;}

    public TermiteNestBlockEntity(BlockPos pos,BlockState state) {super(WorldgenContent.TERMITE_NEST_ENTITY,pos,state);}

    /** Registers the component. Called once from the mod's registration. */
    public static void register() {
        Registry.register(BuiltInRegistries.DATA_COMPONENT_TYPE,
                Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,WORKERS_NAME),WORKERS);
    }

    // ---------------------------------------------------------------- the count

    /** The refill rule over plain numbers: how many are alive at {@code now}. */
    public static int refilled(int workers,long since,long now) {
        long earned=Math.max(0,now-since)/REFILL;
        return (int)Math.min(MAX,Math.max(0,workers)+Math.min(MAX,earned));
    }
    /** How many are alive at {@code now}, the refill included. Writes nothing. */
    public int count(long now) {return refilled(workers,since,now);}
    /** The saved count, with no refill. */
    public int stored() {return workers;}
    public long since() {return since;}

    /** One termite died (not went home, not unloaded). The refill earned so far is folded into the count first, so it is
     *  never counted twice, and the clock starts now if the nest was full or keeps its partial progress if it was not.
     *  Calls {@code setChanged} once. Returns whether there was anyone to kill. */
    public boolean kill(long now) {
        int alive=count(now);
        if(alive<=0) return false;
        if(alive>=MAX) since=now;
        else since+=(long)(alive-workers)*REFILL;
        workers=alive-1;
        setChanged();
        return true;
    }
    /** An item put this nest down: the clock restarts here. */
    public void placedFromItem(long now) {
        since=now;
        setChanged();
    }

    /** No release before this game time. Not saved. */
    public long nextOut() {return nextOut;}
    public void delayRelease(long now) {nextOut=now+100;}
    /** TM-M2: when this nest was last breached (not saved: a reload forgets it, which only means an early alarm). */
    private long lastBreach=Long.MIN_VALUE/2;
    /** False when it was breached less than {@code quiet} ticks before {@code now}. */
    public boolean calm(long now,int quiet) {return now-lastBreach>=quiet;}
    public void breached(long now) {lastBreach=now;}
    public long lastBreach() {return lastBreach;}
    /** TM-M1: a body went home, so the nest rests: no release before {@code until} (now + 600, the hive's nectarless occupation). */
    public void restUntil(long until) {nextOut=Math.max(nextOut,until);}

    @Override public void setChanged() {
        writes++;
        super.setChanged();
    }

    // ---------------------------------------------------------------- the door

    /** The nest's own open face: its four sides in an order hashed from its position, the first whose cell {@code open}
     *  accepts. At most four reads, and nothing kept; the same for a generated nest and a placed one. Null when sealed. */
    public static Direction door(BlockPos pos,Predicate<BlockPos> open) {
        long h=Noise.mix(pos.asLong()^0x7E570005L);
        int start=(int)(h&3),turn=(h&4)==0?1:3;
        for(int i=0;i<4;i++) {
            var side=Direction.from2DDataValue((start+i*turn)&3);
            if(open.test(pos.relative(side))) return side;
        }
        return null;
    }
    /** Whether a cell is a doorway: air or a replaceable plant, with no fluid. */
    public static boolean doorway(BlockState state) {
        return state.getFluidState().isEmpty()&&(state.isAir()||state.canBeReplaced());
    }
    /** The side the generator gives a nest of this position when none is open: the first of the hashed order, so a sealed nest is still one
     *  deterministic block. */
    public static Direction hashedSide(BlockPos pos) {return door(pos,at->true);}
    /** A nest may be loaded before the chunk on the other side of its mouth. */
    static boolean openDoor(BlockGetter level,BlockPos at) {
        return (!(level instanceof LevelReader reader)||reader.hasChunkAt(at))&&doorway(level.getBlockState(at));
    }
    /** The nest's door over a world: the side its mouth is on ({@link TermiteNestBlock#FACING}) while that cell is open (a player's nest
     *  may have been put where it faces a wall), else the first open side of {@link #door(BlockPos,Predicate)}; null when sealed. */
    public static Direction door(BlockGetter level,BlockPos pos) {
        if(level instanceof LevelReader reader&&!reader.hasChunkAt(pos)) return null;
        var state=level.getBlockState(pos);
        if(state.getBlock() instanceof TermiteNestBlock) {
            Direction face=state.getValue(TermiteNestBlock.FACING);
            if(openDoor(level,pos.relative(face))) return face;
        }
        return door(pos,at->openDoor(level,at));
    }

    // ---------------------------------------------------------------- saved, and carried by the item

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        workers=Mth.clamp(input.getIntOr("workers",MAX),0,MAX);
        since=input.getLongOr("since",0L);
    }
    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.putInt("workers",workers);
        output.putLong("since",since);
    }
    @Override protected void applyImplicitComponents(DataComponentGetter getter) {
        super.applyImplicitComponents(getter);
        var in=getter.get(WORKERS);
        if(in!=null) workers=Mth.clamp(in,0,MAX);
    }
    @Override protected void collectImplicitComponents(DataComponentMap.Builder builder) {
        super.collectImplicitComponents(builder);
        // Read through the refill at pickup; with no level there is no clock to read, so no refill is claimed.
        builder.set(WORKERS,level==null?workers:count(level.getGameTime()));
    }
    /** The count is in the component; it must not be in the item's block entity data as well. */
    @Override public void removeComponentsFromTag(ValueOutput output) {
        super.removeComponentsFromTag(output);
        output.discard("workers");
        output.discard("since");
    }
}
