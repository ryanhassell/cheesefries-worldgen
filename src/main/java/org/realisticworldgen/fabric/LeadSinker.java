package org.realisticworldgen.fabric;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.projectile.FishingHook;
import org.realisticworldgen.mixin.FishingBaitMixin;

public final class LeadSinker {
    private LeadSinker() {}

    /** One catch in this many uses the nugget up. */
    public static final int ONE_IN=10;

    /** Which hook each player's line has sunk (a sinker was in the off hand while it was in the water). Weak keys. */
    private static final java.util.Map<ServerPlayer,Integer> SUNK=
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /** Pure: whether this hook tick takes the second clock tick (every other tick, so 1.5x). */
    public static boolean extraTick(int hookAge) {
        return (hookAge&1)==0;
    }

    /** Pure: whether the sinker takes its second tick on this hook tick: never on a cast that bait has paid for, else every other
     *  tick. This is the one rule {@link #tick} asks, so a baited hook with a sinker in hand moves at roe's factor alone. */
    public static boolean sinkerTicks(boolean baitPaid,int hookAge) {
        return !baitPaid&&extraTick(hookAge);
    }

    /** Pure: the 1-in-{@link #ONE_IN} draw for one catch, deterministic in the seed. */
    public static boolean consumed(long seed) {
        long z=seed+0x9E3779B97F4A7C15L;
        z=(z^(z>>>30))*0xBF58476D1CE4E5B9L;
        z=(z^(z>>>27))*0x94D049BB133111EBL;
        z^=z>>>31;
        return Long.remainderUnsigned(z,ONE_IN)==0;
    }

    private static boolean holdsSinker(ServerPlayer player) {
        return player.getOffhandItem().is(NewOreItems.LEAD_NUGGET);
    }

    /** One player, once a tick, called beside {@link Roe#bait}. A null check for anybody who is not fishing. */
    public static void tick(ServerPlayer player) {
        var hook=player.fishing;
        if(hook==null||!hook.isInWater()||!holdsSinker(player)) return;
        boolean baitPaid=Roe.paid(player,hook);
        if(baitPaid) return;
        SUNK.put(player,hook.getId());
        if(!sinkerTicks(baitPaid,hook.tickCount)) return;
        FishingClocks.tick((FishingBaitMixin)(Object)hook);
    }

    /** Called by {@code LeadSinkerMixin} when a line is reeled in with a fish on it. */
    public static void caught(FishingHook hook) {
        if(!(hook.getPlayerOwner() instanceof ServerPlayer player)) return;
        var sunk=SUNK.remove(player);
        if(sunk==null||sunk!=hook.getId()||!holdsSinker(player)) return;
        long seed=hook.getUUID().getLeastSignificantBits()^player.level().getGameTime();
        if(consumed(seed)) player.getOffhandItem().shrink(1);
    }
}
