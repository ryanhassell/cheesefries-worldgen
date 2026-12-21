package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.realisticworldgen.planet.Deposits.Ore;

/** A reading belongs to the clicked specimen, even if the vein has since been mined away. */
final class HandLensItem extends Item {
    private static final String KEY="message."+RealisticWorldgen.ID+".hand_lens.";

    HandLensItem(Properties properties) {super(properties);}

    @Override public InteractionResult useOn(UseOnContext context) {
        var player=context.getPlayer();
        if(player==null||player.isUsingItem()) return InteractionResult.PASS;
        var pos=context.getClickedPos();
        var line=observe(context.getLevel().getBlockState(pos));
        if(line==null) return InteractionResult.PASS;
        if(player instanceof ServerPlayer server) {
            // Recheck the first visible hit. A client-supplied position alone is insufficient.
            if(!sees(pos,server.pick(server.blockInteractionRange(),1f,false))) return InteractionResult.PASS;
            server.sendOverlayMessage(line);
            server.getCooldowns().addCooldown(context.getItemInHand(),12);
        }
        return InteractionResult.SUCCESS;
    }

    static boolean sees(BlockPos pos,HitResult hit) {
        return hit instanceof BlockHitResult block&&block.getType()==HitResult.Type.BLOCK&&pos.equals(block.getBlockPos());
    }

    static Component observe(BlockState state) {
        var block=state.getBlock();
        if(block==OreFloatBlock.of(Ore.JADE)&&state.getValue(OreFloatBlock.WATERLOGGED))
            return Component.translatable(KEY+"jade_float");
        if(state.is(VolcanoContent.OXIDE_ROCK))
            return Component.translatable(KEY+state.getValue(OxideRockBlock.BOXWORK).getSerializedName());
        if(state.is(GossanContent.GREEN)) return Component.translatable(KEY+"green");
        if(state.is(GossanContent.BLUE)) return Component.translatable(KEY+"blue");
        if(state.is(TepuiContent.QUARTZITE)) return Component.translatable(KEY+"quartzite");
        if(block instanceof OreFloatBlock) return Component.translatable(KEY+"float",block.getName());
        var detail=OreTooltips.keyForBlock(block);
        return detail==null?null:Component.translatable(KEY+"ore",block.getName(),Component.translatable(detail));
    }
}
