package org.realisticworldgen.fabric;

import org.realisticworldgen.mixin.FishingBaitMixin;

/** The one rule for the EXTRA tick of a fishing hook's two clocks, shared by {@link Roe} (a tick every tick, twice as fast) and
 *  {@link LeadSinker} (every other tick, 1.5 times as fast).
 *
 *  Why it never takes a clock below 1. Vanilla's {@code FishingHook.catchingFish} (26.3, javap) moves to the next phase only
 *  INSIDE its own decrement: {@code timeUntilHooked -= i; if(timeUntilHooked<=0) {splash; nibble=20..40}} and
 *  {@code timeUntilLured -= i; if(timeUntilLured<=0) {timeUntilHooked=20..80}}. Its branch order is nibble, then hooked&gt;0,
 *  then lured&gt;0, and the last branch (both clocks &lt;=0) REROLLS {@code timeUntilLured=100..600}. A clock that an extra tick
 *  has already carried to 0 is therefore skipped by the decrement-and-test: the next vanilla tick finds both clocks at 0, rerolls
 *  the wait, and the approach or the bite is thrown away (about one phase in three: fishing got SLOWER). Leaving the last tick to
 *  vanilla's own decrement makes the phase change happen where vanilla makes it. {@code FishingClockTests} proves the means
 *  against a faithful copy of the three clocks. */
public final class FishingClocks {
    private FishingClocks() {}

    /** The two clocks, as vanilla holds them ({@code timeUntilLured}, {@code timeUntilHooked}). */
    public record Clocks(int lured,int hooked) {}

    /** Pure: the clocks after one extra tick. Whichever clock is running (the wait first, else the approach) loses one, but never
     *  falls below 1. A clock at 1 (or less) is left for vanilla's own decrement to carry over. */
    public static Clocks extra(Clocks c) {
        if(c.lured()>0) return c.lured()>1?new Clocks(c.lured()-1,c.hooked()):c;
        if(c.hooked()>1) return new Clocks(c.lured(),c.hooked()-1);
        return c;
    }

    /** Glue: one extra tick on the live hook. */
    public static void tick(FishingBaitMixin hook) {
        var before=new Clocks(hook.realisticWorldgen$lured(),hook.realisticWorldgen$hooked());
        var after=extra(before);
        if(after.lured()!=before.lured()) hook.realisticWorldgen$lured(after.lured());
        else if(after.hooked()!=before.hooked()) hook.realisticWorldgen$hooked(after.hooked());
    }
}
