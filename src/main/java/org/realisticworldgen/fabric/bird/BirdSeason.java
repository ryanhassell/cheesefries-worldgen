package org.realisticworldgen.fabric.bird;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.LevelAccessor;
import org.realisticworldgen.fabric.mob.MobSpawns;
import org.realisticworldgen.fabric.season.Seasons;
import org.realisticworldgen.planet.Year;

/** R336, R366. The year, and where in it a place is.
 *
 *  R336's checklist ends with "and it answers the season in doing all of it". The bird year IS the world's one calendar
 *  (SEASONS.md 3.1, SN-6a): {@link Seasons#tick} counts it, a year is {@link Year#DAYS} days of it, and a place's position
 *  in it is read from that calendar, from the HEMISPHERE the place is in (its season latitude), and from how warm it is.
 *  The bird year starts a half-eighth after the calendar's: bird phase 0 is the calendar's mid-winter (.875), so the
 *  breeding middle {@link #BREEDING_MIDDLE} (.25) is the calendar's mid-spring (.125), and the bird seasons below stay
 *  where they always were. {@link #phaseOf} is that rebase and nothing else.
 *
 *  THE HEMISPHERE IS THE POINT. The planet has real geometry and a real latitude, so a bird on the far side of the equator
 *  must breed half a year out of step with one on this side, and a player who sails south must find the birds at a different
 *  stage. Taking the sign of the latitude costs one field read and is the difference between a season and a global
 *  timer with a season's name on it.
 *
 *  AND THE TROPICS BARELY HAVE ONE. A breeding window at the equator is long and soft -- there is no hard winter to
 *  be caught by -- and towards the poles it is short and sharp, because there is one brief stretch when the young can
 *  be raised at all. So the window's WIDTH is read from the column's own temperature, which is the same field every
 *  other causal rule in this project reads, rather than from a constant.
 *
 *  Everything here is arithmetic on a long and one column read, through the thread-safe snapshot ({@link Seasons#tick}
 *  never observes the weather clock). Nothing is cached, nothing is built, and a bird asks it a few times a minute at most. */
public final class BirdSeason {
    private BirdSeason() {}

    /** The old 96-day bird year, kept ONLY as an age constant: {@code Whale.OLD_AGE} is one of these. The bird year itself
     *  is the calendar's {@link Year#TICKS} (32 days); nothing seasonal reads these two any more. */
    public static final int YEAR_DAYS=96;
    public static final long YEAR=YEAR_DAYS*24000L;
    /** The bird year's start, as a share of the calendar year: bird phase 0 is the calendar's mid-winter. */
    public static final float CALENDAR_OFFSET=.125F;
    /** Where in the year the breeding window is centred, as a share of it: a quarter in, which is spring. */
    public static final float BREEDING_MIDDLE=.25F;
    /** Half-widths of the breeding window at the equator and at the pole, as shares of the year. */
    public static final float WIDE=.30F,NARROW=.10F;
    /** The temperature, on the climate table's own scale, at which the window is at its widest. */
    public static final double WARM=.45;

    /** The bird phase of a calendar year phase (0..1): the rebase of SN-6a. Calendar .125 is bird .25, .375 is .5, .625 is
     *  .75 and .875 is 0. Pure. */
    public static float phaseOf(float calendarPhase) {
        return (calendarPhase+CALENDAR_OFFSET)%1F;
    }
    /** The bird phase at a season tick on the northern side, 0 at the turn of the bird year to just under 1. */
    public static float phaseAt(long seasonTick) {
        return phaseOf(Year.phase(seasonTick));
    }
    /** The bird phase at a season tick for a place on one side of the equator: the far side is half a year out of step. */
    public static float phaseAt(long seasonTick,boolean southern) {
        float phase=phaseAt(seasonTick);
        return southern?(phase+.5F)%1F:phase;
    }
    /** Where the world is in its year at the northern reference. Read from the calendar ({@link Seasons#tick}) and not the
     *  day clock or the game time: the calendar is the one authority, it moves with {@code /season}, and it is safe on any
     *  thread (a worldgen region reads through its level). */
    public static float phase(LevelAccessor level) {
        return phaseAt(Seasons.tick(level));
    }
    /** Where a PLACE is in its year, which is half a year out of step across the equator. */
    public static float phase(LevelAccessor level,BlockPos pos) {
        return phaseAt(Seasons.tick(level),southern(level,pos));
    }
    /** Whether a position is in the southern hemisphere: its season latitude is below the equator. False where there is no
     *  planet behind the level, which makes a superflat test world one hemisphere rather than no hemispheres. */
    public static boolean southern(LevelAccessor level,BlockPos pos) {
        return Seasons.seasonLatitude(level,pos)<0;
    }

    /** How far into the breeding season a place is, 0 outside it and 1 at the height of it, eased at both ends so a
     *  season comes on and goes off rather than switching. This is the one call a bird makes. */
    public static float breeding(LevelAccessor level,BlockPos pos) {
        float half=halfWidth(level,pos);
        float away=Math.abs(wrapped(phase(level,pos)-BREEDING_MIDDLE));
        if(away>=half) return 0;
        float in=1-away/half;
        return in*in*(3-2*in);
    }
    /** Whether a place is in its breeding season at all: the cheap gate a bird tests before it does anything else. */
    public static boolean nesting(LevelAccessor level,BlockPos pos) {return breeding(level,pos)>.12F;}

    /** Half the width of the breeding window here: wide in the warm, narrow towards the poles. */
    public static float halfWidth(LevelAccessor level,BlockPos pos) {
        var planet=MobSpawns.planet(level);
        if(planet==null) return WIDE;
        double warmth=planet.column(pos.getX(),pos.getZ()).temperature();
        return Mth.lerp((float)Math.clamp(warmth/WARM,0,1),NARROW,WIDE);
    }
    /** R306. THE FOUR SEASONS, for an animal whose year is not a breeding window but a round of work: a squirrel gathers
     *  and buries in autumn, digs up in winter, and its forgotten caches come up in spring. Cut from the same year and the
     *  same hemisphere as {@link #breeding}, so spring is the breeding window's own middle: the season a bird nests in is
     *  the season an acorn comes up in, on both sides of the equator. */
    public enum Season {SPRING,SUMMER,AUTUMN,WINTER}
    /** Where each season starts, as a share of a place's year: spring about the breeding middle, and winter across the
     *  turn of the year. */
    public static final float SPRING_FROM=.12F,SUMMER_FROM=.40F,AUTUMN_FROM=.58F,WINTER_FROM=.86F;
    public static Season season(LevelAccessor level,BlockPos pos) {return season(phase(level,pos));}
    public static Season season(float phase) {
        if(phase>=WINTER_FROM||phase<SPRING_FROM) return Season.WINTER;
        if(phase<SUMMER_FROM) return Season.SPRING;
        return phase<AUTUMN_FROM?Season.SUMMER:Season.AUTUMN;
    }

    /** A signed distance round a circle of circumference 1, in (-.5, .5]. */
    private static float wrapped(float turns) {
        float t=turns-Mth.floor(turns);
        return t>.5F?t-1:t;
    }
}
