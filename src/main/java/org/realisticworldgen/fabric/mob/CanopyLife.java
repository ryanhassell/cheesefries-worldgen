package org.realisticworldgen.fabric.mob;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;

/** R401. THE THREE THINGS IN THE CANOPY THAT THE SUGAR GLIDER NEEDS AND THAT ARE NOT BUILT YET.
 *
 *  R401 asks for the glider to be wired to R303's tree hollows, R307's woodpecker sap wells and R313's owls. On the day
 *  it was written, none of the three was on the trunk: the hollows and the woodpecker are on a paused branch
 *  ({@code pkg/hollows}) and the owls are not started. Writing the glider to reach into classes that do not exist would
 *  not compile, and writing it to a private copy of a tree hollow would mean the hollow gets built twice and the two
 *  disagree.
 *
 *  So each of the three is ONE NAMED SEAM here, with the exact contract the glider expects written against it. The
 *  branch that builds the real thing calls the one setter and every glider in the world starts using it -- nothing in
 *  {@link org.realisticworldgen.fabric.SugarGlider} changes, and nothing in this class needs to know what a hollow is.
 *  Until then each seam answers "nothing here", and the glider has a fallback that is honest about being one:
 *  it dens in a leaf nest it makes in a fork, it drinks nothing, and it fears any mob that is hunting it.
 *
 *  Every seam is a single method, deliberately: a method is a thing a branch can implement in an afternoon, and an
 *  interface with five methods on it is a thing the other branch has to argue with. */
public final class CanopyLife {
    private CanopyLife() {}

    // ---------------------------------------------------------------- R303: the tree hollow

    /** R303 SEAM. Where the nearest TREE HOLLOW is that an animal could den in.
     *
     *  What the glider expects of an implementation, exactly:
     *  <ul>
     *  <li>{@code from} is the glider's own block, {@code radius} is in blocks and is small -- 24 at the most -- so
     *      this may be a straight scan of the hollows a chunk already knows about and must not be a world search;</li>
     *  <li>the position returned is the BLOCK OF THE HOLLOW ITSELF -- the hollowed trunk block, not the air in front
     *      of it; the glider paths to the block under it and climbs;</li>
     *  <li>null means there is no hollow in range, which is the normal answer in a young wood;</li>
     *  <li>it is called at most once every {@link #HOLLOW_EVERY} ticks per glider, and only by a glider that has lost
     *      its den, so it may be as dear as one chunk lookup.</li>
     *  </ul>
     *  R401 also asks that the glider COMPETE with the woodpecker for hollows. That competition is the woodpecker's to
     *  run -- it is the one that cuts them -- so all the glider promises is that {@link #den} is told when it takes
     *  one, and the branch that owns hollows can refuse the next asker. */
    @FunctionalInterface public interface Hollows {
        @Nullable BlockPos hollowNear(Level level,BlockPos from,int radius);
    }
    /** How often one glider may ask. A glider without a den asks; a glider with one never does. */
    public static final int HOLLOW_EVERY=200;

    private static Hollows hollows=(level,from,radius)->null;
    /** Called once by R303's branch when it registers its hollows. */
    public static void hollows(Hollows found) {hollows=found;hollowsWired=true;}
    public static @Nullable BlockPos hollowNear(Level level,BlockPos from,int radius) {
        return hollows.hollowNear(level,from,radius);
    }
    /** True while R303 is actually wired in, so a report can say whether a den is a hollow or the fallback leaf nest. */
    public static boolean hollowsLive() {return hollowsWired;}
    private static boolean hollowsWired;

    /** R303 SEAM. Tell the hollow it has a tenant, so the woodpecker can be refused it and so a hollow with a colony in
     *  it can be drawn or heard as occupied. {@code count} is how many gliders are in it now; zero means they left. */
    @FunctionalInterface public interface Den {
        void denned(Level level,BlockPos hollow,int count);
    }
    private static Den den=(level,hollow,count)->{};
    public static void den(Den told) {den=told;hollowsWired=true;}
    public static void denned(Level level,BlockPos hollow,int count) {den.denned(level,hollow,count);}

    // ---------------------------------------------------------------- R307: the sap well

    /** R307 SEAM. Where the nearest SAP WELL is that is running.
     *
     *  What the glider expects:
     *  <ul>
     *  <li>a well a WOODPECKER HAS ALREADY CUT and that currently has sap in it -- a dry well must not be returned,
     *      because the glider's whole visible behaviour at one is drinking and it would stand at a dry hole;</li>
     *  <li>the position of the WELL BLOCK on the trunk; the glider climbs to it and clings beside it;</li>
     *  <li>null when there is none in range, which is the answer in a wood with no woodpecker in it.</li>
     *  </ul>
     *  And it expects {@link #drank} to be honoured: a well that several animals drink from runs down. The glider does
     *  not decide how fast; it only says that it took a drink. */
    @FunctionalInterface public interface SapWells {
        @Nullable BlockPos wellNear(Level level,BlockPos from,int radius);
    }
    private static SapWells wells=(level,from,radius)->null;
    public static void sapWells(SapWells found) {wells=found;}
    public static @Nullable BlockPos sapWellNear(Level level,BlockPos from,int radius) {
        return wells.wellNear(level,from,radius);
    }
    /** R307 SEAM. One animal took one drink from this well. */
    @FunctionalInterface public interface Drank {void drank(Level level,BlockPos well);}
    private static Drank drank=(level,well)->{};
    public static void drank(Drank told) {drank=told;}
    public static void tookADrink(Level level,BlockPos well) {drank.drank(level,well);}

    // ---------------------------------------------------------------- R313: the owl

    /** R313 SEAM. Is this entity a thing that hunts a glider out of the air at night?
     *
     *  What the glider expects: TRUE for R313's owls and for anything else that takes a small mammal from the canopy,
     *  FALSE for everything else including a player. The glider calls it on mobs it can already see -- never as a
     *  search -- so it must be a type test and nothing more.
     *
     *  The glider's half of the bargain is the ALARM: the animal that sees the owl calls, every glider within earshot
     *  freezes flat against its trunk and stops gliding while the owl is up, and a player who hears a wood full of
     *  gliders go silent has learned that something is hunting. That is R401's "a colony's alarm is how a player learns
     *  an owl is hunting", and it works the moment this predicate is wired in. Until then the glider still alarms, but
     *  only at whatever is already hunting it, which is less than the requirement asks for. */
    @FunctionalInterface public interface Owls {boolean isOwl(Entity entity);}
    private static Owls owls=entity->false;
    public static void owls(Owls test) {owls=test;owlsWired=true;}
    public static boolean isOwl(Entity entity) {return owls.isOwl(entity);}
    /** True while R313 is wired in: what a report and a census use to say the alarm is real rather than a seam. */
    public static boolean owlsLive() {return owlsWired;}
    private static boolean owlsWired;
}
