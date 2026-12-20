package org.realisticworldgen.fabric.bird;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Prediction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** Shared hand handling for burrows, wall nests and hollow clutches. */
public final class NestEggInteraction {
    private NestEggInteraction() {}

    /** A late callback cannot move a clutch for a dead or unauthorized player. */
    public static boolean canEdit(ServerLevel level,BlockPos pos,Player player) {
        return player!=null&&player.level()==level&&player.isAlive()&&!player.isSpectator()
                &&player.mayBuild()&&level.mayInteract(player,pos);
    }

    public static boolean canDeposit(ServerLevel level,BlockPos pos,Player player,InteractionHand hand,ItemStack offered) {
        return canEdit(level,pos,player)&&player.getItemInHand(hand)==offered&&!offered.isEmpty();
    }

    /** Called only when no deposit succeeded. Vanilla tries withdrawal for TRY_WITH_EMPTY_HAND. */
    public static InteractionResult fallback(InteractionHand hand,ItemStack offered,Player player) {
        return fallback(hand,offered,player==null?ItemStack.EMPTY:player.getOffhandItem(),BirdContent.BIRD_EGG);
    }

    static InteractionResult fallback(InteractionHand hand,ItemStack offered,ItemStack offhand,Item egg) {
        if(offered.is(egg)) return InteractionResult.FAIL;
        if(hand==InteractionHand.MAIN_HAND&&offered.isEmpty()&&offhand.is(egg)) return InteractionResult.PASS;
        return InteractionResult.TRY_WITH_EMPTY_HAND;
    }

    /** Hand collection is independent of block drops. Vanilla returns any overflow at the player. */
    static void give(Inventory inventory,ItemStack eggs,int count) {
        eggs.setCount(count);
        inventory.placeItemBackInInventory(eggs,true,Prediction.SERVER_ONLY);
    }
}
