package org.realisticworldgen.fabric;

import java.util.function.Consumer;
import net.minecraft.advancements.triggers.CriteriaTriggers;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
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
    static final String OBSERVED="observed_with_lens";

    HandLensItem(Properties properties) {super(properties);}

    @Override public InteractionResult useOn(UseOnContext context) {
        var player=context.getPlayer();
        if(player==null||player.isUsingItem()) return InteractionResult.PASS;
        var pos=context.getClickedPos();
        if(player instanceof ServerPlayer server) {
            // Confirm the first visible hit before reading a block or recording any observation.
            if(!sees(pos,server.pick(server.blockInteractionRange(),1f,false))) return InteractionResult.PASS;
            var line=observe(server.level().getBlockState(pos),page->note(server,page));
            if(line==null) return InteractionResult.PASS;
            server.sendOverlayMessage(line);
            server.getCooldowns().addCooldown(context.getItemInHand(),12);
        } else if(observe(context.getLevel().getBlockState(pos))==null) return InteractionResult.PASS;
        return InteractionResult.SUCCESS;
    }

    private static void note(ServerPlayer player,String page) {
        var id=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"prospecting/"+page);
        var entry=player.level().getServer().getAdvancements().get(id);
        if(entry==null) return;
        var criterion=entry.value().criteria().get(OBSERVED);
        if(criterion==null||criterion.trigger()!=CriteriaTriggers.IMPOSSIBLE) return;
        var book=player.getAdvancements();
        if(!book.getOrStartProgress(entry).isDone()) book.award(entry,OBSERVED);
    }

    static boolean sees(BlockPos pos,HitResult hit) {
        return hit instanceof BlockHitResult block&&block.getType()==HitResult.Type.BLOCK&&pos.equals(block.getBlockPos());
    }

    static Component observe(BlockState state) {
        return observe(state,page->{});
    }

    /** Observation can teach a page without awarding any harvest or pan criterion. A garden plant is the same species. */
    static Component observe(BlockState state,Consumer<String> learn) {
        var block=state.getBlock();
        var flower=IndicatorFlowers.species(block);
        if(flower!=null) {
            learn.accept(flower.path);
            return Component.translatable(KEY+flower.path,block.getName());
        }
        if(block instanceof OreFloatBlock) {
            learn.accept("float");
            if(block==OreFloatBlock.of(Ore.JADE)&&state.getValue(OreFloatBlock.WATERLOGGED)) {
                learn.accept("jade_float");
                return Component.translatable(KEY+"jade_float");
            }
            return Component.translatable(KEY+"float",block.getName());
        }
        if(state.is(VolcanoContent.OXIDE_ROCK)) {
            learn.accept("rust");
            return Component.translatable(KEY+state.getValue(OxideRockBlock.BOXWORK).getSerializedName());
        }
        if(state.is(GossanContent.GREEN)||state.is(GossanContent.BLUE)) {
            learn.accept("copper");
            return Component.translatable(KEY+(state.is(GossanContent.GREEN)?"green":"blue"));
        }
        if(state.is(TepuiContent.QUARTZITE)) return Component.translatable(KEY+"quartzite");
        var detail=OreTooltips.keyForBlock(block);
        return detail==null?null:Component.translatable(KEY+"ore",block.getName(),Component.translatable(detail));
    }
}
