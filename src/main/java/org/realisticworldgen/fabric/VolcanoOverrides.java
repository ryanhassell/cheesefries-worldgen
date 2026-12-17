package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.realisticworldgen.planet.VolcanoClock;
import org.realisticworldgen.planet.VolcanoClock.State;
import org.realisticworldgen.planet.VolcanoClock.Style;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;

/**
 * VOLCANOES-V2 2.5, card VO-5b: the operator's overrides of the eruption clock, per level, saved with the world. An override
 * is {@code {edifice id -> (state, from, until)}}; the EFFECTIVE state of an edifice is its override while the game tick is
 * inside {@code [from, until)}, and the pure {@link VolcanoClock} after that (the clock is a function of the tick alone, so it
 * simply resumes where it would have been).
 *
 * <p>The same saved data keeps the point the spawn-phased edifice was chosen from ({@link #phasePoint}): the clock phases the
 * ACTIVE edifice nearest the spawn so a new player meets a restless one, and that choice must not move if an operator later
 * runs {@code /setworldspawn}.
 *
 * <p>Pure apart from the {@link SavedData} base (no level, no server): the unit tests drive it directly.
 */
public final class VolcanoOverrides extends SavedData {
    public static final int SCHEMA = 1, MAX_OVERRIDES = 4096;

    /** One override: {@code from} inclusive, {@code until} exclusive, both game ticks. */
    public record Override(int id, State state, long from, long until) {
        public Override {
            if(id < 0) throw new IllegalArgumentException("volcano id " + id);
            if(state == null) throw new IllegalArgumentException("state required");
            if(until <= from) throw new IllegalArgumentException("override ends before it starts");
        }
        public boolean covers(long tick) {return tick >= from && tick < until;}
    }

    /** The state an edifice is in at a tick, as every consumer reads it. {@code start} is the first tick of the phase (an
     *  override's {@code from}); {@code timed} is false for an edifice that never cycles (DORMANT, EXTINCT), whose
     *  {@code start} is 0 and means nothing. */
    public record View(State state, Style style, long start, boolean overridden, boolean timed) {
        public long ticksIn(long tick) {return tick - start;}
    }

    private record Raw(int schema, List<Override> overrides, Optional<Double> phaseX, Optional<Double> phaseZ) {}

    private static final Codec<State> STATE_CODEC = Codec.STRING.flatXmap(name -> {
        try {return DataResult.success(State.valueOf(name));}
        catch(IllegalArgumentException e) {return DataResult.error(() -> "unknown volcano state " + name);}
    }, state -> DataResult.success(state.name()));
    private static final Codec<Override> OVERRIDE_CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.fieldOf("id").forGetter(Override::id),
            STATE_CODEC.fieldOf("state").forGetter(Override::state),
            Codec.LONG.fieldOf("from").forGetter(Override::from),
            Codec.LONG.fieldOf("until").forGetter(Override::until)
    ).apply(i, Override::new));
    private static final Codec<Raw> RAW_CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.fieldOf("schema").forGetter(Raw::schema),
            OVERRIDE_CODEC.listOf(0, MAX_OVERRIDES).fieldOf("overrides").forGetter(Raw::overrides),
            Codec.DOUBLE.optionalFieldOf("phase_x").forGetter(Raw::phaseX),
            Codec.DOUBLE.optionalFieldOf("phase_z").forGetter(Raw::phaseZ)
    ).apply(i, Raw::new));
    public static final Codec<VolcanoOverrides> CODEC = RAW_CODEC.flatXmap(VolcanoOverrides::decode, d -> DataResult.success(d.raw()));
    public static final SavedDataType<VolcanoOverrides> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "volcano_overrides"), VolcanoOverrides::new, CODEC, DataFixTypes.LEVEL);

    private final TreeMap<Integer, Override> overrides = new TreeMap<>();
    private double phaseX, phaseZ;
    private boolean phaseSet;

    public VolcanoOverrides() {}

    /** The override of an edifice that is in force at {@code tick}, or null. */
    public Override active(int id, long tick) {
        var o = overrides.get(id);
        return o != null && o.covers(tick) ? o : null;
    }

    /** Every stored override (expired ones included until {@link #prune}), by edifice id. */
    public List<Override> all() {return List.copyOf(overrides.values());}

    public int size() {return overrides.size();}

    /** Forces {@code id} into {@code state} for {@code [from, until)}, replacing any override it had; expired overrides of
     *  other edifices are dropped. False when the table is full of live overrides. */
    public boolean set(int id, State state, long from, long until) {
        var o = new Override(id, state, from, until);
        prune(from);
        if(!overrides.containsKey(id) && overrides.size() >= MAX_OVERRIDES) return false;
        overrides.put(id, o);
        setDirty();
        return true;
    }

    /** Removes the override of {@code id}; true when there was one. */
    public boolean clear(int id) {
        if(overrides.remove(id) == null) return false;
        setDirty();
        return true;
    }

    /** Drops every override that ended at or before {@code tick}. */
    public void prune(long tick) {
        if(overrides.values().removeIf(o -> o.until <= tick)) setDirty();
    }

    /** The effective state of an edifice at {@code tick}: the override in force, else the clock. An override of ERUPTING or
     *  COOLING takes the style of the clock's own eruption when the clock is in one, else the kind's default; SLEEPING and
     *  RESTLESS have none. */
    public View effective(VolcanoClock clock, long tick) {
        var o = active(clock.id(), tick);
        var natural = clock.phase(tick);
        if(o != null) {
            Style style = switch(o.state()) {
                case ERUPTING, COOLING -> natural.style() != Style.NONE ? natural.style() : VolcanoClock.defaultStyle(clock.kind());
                default -> Style.NONE;
            };
            return new View(o.state(), style, o.from(), true, true);
        }
        boolean timed = clock.activity() == VolcanoClock.Activity.ACTIVE;
        return new View(natural.state(), natural.style(), timed ? natural.start() : 0, false, timed);
    }

    // ---------------------------------------------------------------- the spawn-phasing point

    public boolean hasPhasePoint() {return phaseSet;}
    public double phaseX() {return phaseX;}
    public double phaseZ() {return phaseZ;}

    /** Remembers where the spawn was when the clocks were first made (only the first call counts). */
    public void rememberPhasePoint(double x, double z) {
        if(phaseSet) return;
        phaseX = x;
        phaseZ = z;
        phaseSet = true;
        setDirty();
    }

    // ---------------------------------------------------------------- saving

    private Raw raw() {
        var list = new ArrayList<>(overrides.values());
        list.sort(Comparator.comparingInt(Override::id));
        return new Raw(SCHEMA, list, phaseSet ? Optional.of(phaseX) : Optional.empty(), phaseSet ? Optional.of(phaseZ) : Optional.empty());
    }

    private static DataResult<VolcanoOverrides> decode(Raw raw) {
        if(raw.schema() != SCHEMA) return DataResult.error(() -> "unsupported volcano overrides schema " + raw.schema());
        var data = new VolcanoOverrides();
        for(var o : raw.overrides()) {
            if(data.overrides.putIfAbsent(o.id(), o) != null) return DataResult.error(() -> "duplicate volcano override " + o.id());
        }
        if(raw.phaseX().isPresent() && raw.phaseZ().isPresent()) {
            data.phaseX = raw.phaseX().get();
            data.phaseZ = raw.phaseZ().get();
            data.phaseSet = Double.isFinite(data.phaseX) && Double.isFinite(data.phaseZ);
        }
        return DataResult.success(data);
    }
}
