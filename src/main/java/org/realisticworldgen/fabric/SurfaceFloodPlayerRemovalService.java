package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import org.realisticworldgen.planet.SurfaceRiverStage;

/**
 * Protective player-removal boundary for the dormant generated-flood marker.
 * The first edit is cancelled after staging its tombstone; only a later codec-loaded tombstone permits vanilla removal.
 */
final class SurfaceFloodPlayerRemovalService {
    private SurfaceFloodPlayerRemovalService() {}
    static void register() {
        PlayerBlockBreakEvents.BEFORE.register((level,player,pos,state,entity)->
                !(level instanceof ServerLevel server)||!state.is(WorldgenContent.SURFACE_FLOOD_WATER)||permit(server,pos));
        UseBlockCallback.EVENT.register((player,level,hand,hit)->{
            if(!(level instanceof ServerLevel server)||!level.getBlockState(hit.getBlockPos()).is(WorldgenContent.SURFACE_FLOOD_WATER)
                    ||!removalUse(player.getItemInHand(hand).getItem()))return InteractionResult.PASS;
            return permit(server,hit.getBlockPos())?InteractionResult.PASS:InteractionResult.FAIL;
        });
    }
    static boolean removalUse(Item item){return item==Items.BUCKET||item instanceof BucketItem||item instanceof BlockItem;}
    static boolean permit(ServerLevel level,BlockPos pos) {
        var data=level.getDataStorage().computeIfAbsent(SurfaceRiverFloodEffectSavedData.TYPE);
        return permits(data,new SurfaceRiverStage.Cell(pos.getX(),pos.getY(),pos.getZ()));
    }
    static boolean permits(SurfaceRiverFloodEffectSavedData data,SurfaceRiverStage.Cell cell) {
        var state=data.requestPlayerRemoval(cell);
        return state==SurfaceRiverFloodEffectSavedData.PlayerRemovalState.UNOWNED
                ||state==SurfaceRiverFloodEffectSavedData.PlayerRemovalState.PERMITTED;
    }
}
