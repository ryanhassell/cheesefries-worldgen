package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LevelEvent;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

/** Breaks a picked virtual weather cover while leaving its exact native host for a later break. */
public final class WeatherLoggedCoverBreaks {
    record BreakPlan(@Nullable BlockState effectState,@Nullable BlockState lootState,boolean wearTool) {}

    public static void register() {
        PlayerBlockBreakEvents.BEFORE.register((level,player,pos,state,entity)->{
            if(!(level instanceof ServerLevel server)||!(player instanceof ServerPlayer serverPlayer))return true;
            var entry=WeatherLoggedCoverAccess.get(server,pos);if(entry==null)return true;
            breakCover(server,serverPlayer,pos,entry);
            // Removal failure means ownership changed concurrently. Preserve the native host either way; a fresh
            // second attempt will see the authoritative state and may proceed normally.
            return false;
        });
    }

    private static boolean breakCover(ServerLevel level,ServerPlayer player,BlockPos pos,
                                      WeatherLoggedCoverData.Entry entry) {
        Block registeredIce=level.registryAccess().lookupOrThrow(Registries.BLOCK)
                .getOptional(IceSheetBlock.KEY).orElse(null);
        BlockState iceState=registeredIce instanceof IceSheetBlock?registeredIce.defaultBlockState():null;
        BreakPlan plan=plan(entry,player.preventsBlockDrops(),iceState);
        if(!WeatherLoggedCoverAccess.remove(level,pos,entry.kind(),entry.host()))return false;
        if(plan.effectState()!=null)
            level.levelEvent(player,LevelEvent.PARTICLES_DESTROY_BLOCK,pos,Block.getId(plan.effectState()));
        if(plan.lootState()==null)return true;
        ItemStack tool=player.getMainHandItem(),originalTool=tool.copy();
        boolean correctTool=player.hasCorrectToolForDrops(plan.lootState());
        if(plan.wearTool())tool.mineBlock(level,plan.lootState(),pos,player);
        if(correctTool)plan.lootState().getBlock().playerDestroy(level,player,pos,plan.lootState(),null,originalTool);
        return true;
    }

    static BreakPlan plan(WeatherLoggedCoverData.Entry entry,boolean preventsDrops,@Nullable BlockState iceState) {
        BlockState synthetic=syntheticState(entry,iceState);
        BlockState effect=entry.kind()==WeatherLoggedCoverData.Kind.POWDER
                ?Blocks.POWDER_SNOW.defaultBlockState():synthetic;
        return preventsDrops||synthetic==null?new BreakPlan(effect,null,false)
                :new BreakPlan(effect,synthetic,true);
    }

    static @Nullable BlockState syntheticState(WeatherLoggedCoverData.Entry entry,@Nullable BlockState iceState) {
        return switch(entry.kind()) {
            case SNOW->Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS,entry.layers());
            case ICE->iceState==null||!(iceState.getBlock() instanceof IceSheetBlock)?null:iceState
                    .setValue(IceSheetBlock.LAYERS,entry.layers()).setValue(IceSheetBlock.NATURAL,entry.natural());
            case POWDER,PUDDLE->null;
        };
    }

    private WeatherLoggedCoverBreaks() {}
}
