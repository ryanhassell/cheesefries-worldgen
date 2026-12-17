package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.Item;

/** Protective player callbacks; seasonal projection remains independently disabled. */
final class SeasonalCanopyPlayerEdits {
    private SeasonalCanopyPlayerEdits() {}
    static void register() {
        PlayerBlockBreakEvents.BEFORE.register((level,player,pos,state,entity)->{
            if(level instanceof net.minecraft.server.level.ServerLevel server)
                SeasonalCanopyProvenanceService.stagePlayerEdit(server,pos);
            return true;
        });
        // Waterlogging followed by draining can restore the exact generated leaf state before a projection pass.
        // Retire ownership before the interaction instead: a failed bucket use can conservatively give up weather
        // ownership, but can never make a player-edited leaf weather-owned again.
        UseBlockCallback.EVENT.register((player,level,hand,hit)->{
            if(level instanceof net.minecraft.server.level.ServerLevel server&&exactStateReplacementRisk(player.getItemInHand(hand).getItem()))
                SeasonalCanopyProvenanceService.stagePlayerEdit(server,hit.getBlockPos());
            return InteractionResult.PASS;
        });
    }

    static boolean exactStateReplacementRisk(Item item) {return item instanceof BucketItem;}
}
