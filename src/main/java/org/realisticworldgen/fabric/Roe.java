package org.realisticworldgen.fabric;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import org.realisticworldgen.mixin.FishingBaitMixin;

/** R397. SALMON ROE as BAIT, which is the other half of what the requirement asks the eggs to be.
 *
 *  "A player can dig a redd for roe -- A FOOD, AND THE BEST BAIT IN THE GAME FOR LINE FISHING -- at the cost of the
 *  fish that would have come from it." The food is an item property ({@link WorldgenContent#SALMON_ROE}). The bait is
 *  this, and it is deliberately the smallest thing that could honestly be called bait:
 *
 *  <ul>
 *  <li>Bait (SF-21: {@code #realistic_worldgen:fishing_bait}, salmon roe among it) IN THE OFF HAND when the line goes in baits the hook, and ONE egg is taken for it. A cast, an egg; no
 *      egg, no bait. That is the cost, and it is what keeps a redd worth something after it is dug.</li>
 *  <li>While a hook is baited the fish come TWICE AS FAST. Nothing else changes -- not the loot, not the enchantments,
 *      not the rod -- because vanilla's fishing is a wait, and halving the wait is the whole of what better bait does
 *      to one.</li>
 *  </ul>
 *
 *  It is done by ticking the hook's own two clocks a second time rather than by injecting into vanilla's fishing
 *  method: {@link FishingBaitMixin} is an accessor and nothing else, so no other mod's fishing changes can collide
 *  with it, and a world without this mod's blocks in it never reaches the first line below. */
public final class Roe {
    private Roe() {}
    public static final TagKey<Item> FISHING_BAIT=TagKey.create(
            Registries.ITEM,Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"fishing_bait"));

    /** Which hook each player has already paid an egg for, so one cast costs one egg and holding the line out does
     *  not eat a stack. Weak keys: a player who logs out takes their entry with them. */
    private static final java.util.Map<ServerPlayer,Integer> BAITED=
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /** SF-21: the bait is anything in {@code #realistic_worldgen:fishing_bait} (salmon roe, an earthworm, a minnow), and a cast
     *  spends exactly one of it. {@code isBait} is the tag test, passed in so the spend can be stated without a tag reload.
     *  @return whether one was spent */
    public static boolean spend(net.minecraft.world.item.ItemStack stack,boolean isBait) {
        if(!isBait||stack.isEmpty()) return false;
        stack.shrink(1);
        return true;
    }

    public static boolean paid(ServerPlayer player,net.minecraft.world.entity.projectile.FishingHook hook) {
        var paid=BAITED.get(player);
        return paid!=null&&paid==hook.getId();
    }

    /** One player, once a tick. Four field reads and a null check for anybody who is not fishing, which is everybody
     *  almost all of the time. */
    public static void bait(ServerPlayer player) {
        var hook=player.fishing;
        if(hook==null||!hook.isInWater()) return;
        var paid=BAITED.get(player);
        if(paid==null||paid!=hook.getId()) {
            var offhand=player.getOffhandItem();
            if(!spend(offhand,offhand.is(FISHING_BAIT))) return;
            BAITED.put(player,hook.getId());
        }
        // The second tick of the hook's own clocks (never below 1: see FishingClocks).
        FishingClocks.tick((FishingBaitMixin)(Object)hook);
    }
}
