package org.realisticworldgen.fabric.season;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.realisticworldgen.fabric.RealisticWorldgen;
import org.realisticworldgen.planet.season.SeasonCalendar;

/** The season calendar of one planet level (SEASONS.md 3.1), id {@code realistic_worldgen:season_calendar}, schema 1.
 *  A missing record is the identity calendar, so an existing world opens with every behaviour unchanged. The stored form is
 *  the flat long list of {@link SeasonCalendar#toLongs()}; a record that fails validation is an error (the level then
 *  starts from the identity calendar, as for every saved data type). */
public final class SeasonCalendarSavedData extends SavedData {
    public static final int SCHEMA = 1;

    public static final Codec<SeasonCalendarSavedData> CODEC = Codec.LONG.listOf().flatXmap(
            list -> {
                try {
                    long[] flat = list.stream().mapToLong(Long::longValue).toArray();
                    return DataResult.success(new SeasonCalendarSavedData(SeasonCalendar.fromLongs(flat)));
                } catch (IllegalArgumentException e) {
                    return DataResult.error(() -> "invalid season calendar: " + e.getMessage());
                }
            },
            data -> DataResult.success(java.util.Arrays.stream(data.calendar.toLongs()).boxed().toList()));

    public static final SavedDataType<SeasonCalendarSavedData> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "season_calendar"),
            SeasonCalendarSavedData::new, CODEC, DataFixTypes.LEVEL);

    private SeasonCalendar calendar;

    public SeasonCalendarSavedData() {
        this(SeasonCalendar.identity());
    }

    SeasonCalendarSavedData(SeasonCalendar calendar) {
        this.calendar = calendar;
    }

    public SeasonCalendar calendar() {
        return calendar;
    }

    /** Replaces the calendar; marks the data dirty only when it changed. */
    public void set(SeasonCalendar next) {
        if (next == null) throw new IllegalArgumentException("missing season calendar");
        if (!next.equals(calendar)) {
            calendar = next;
            setDirty();
        }
    }
}
