package org.realisticworldgen.fabric;

import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BrushableBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import static org.realisticworldgen.fabric.FieldSurvey.Clue.*;
import static org.realisticworldgen.fabric.FieldSurvey.Sample;

/** Compare a visible brush find with a known metal. Never unpack a table, inspect a seed or change the find. */
final class GildedFind {
    private GildedFind() {}
    static final String KEY="message."+RealisticWorldgen.ID+".gilded_find.";
    static Component text(String key) {return Component.translatable(KEY+key);}

    static boolean reference(ItemStack stack) {
        return stack.is(Items.GOLD_NUGGET)||stack.is(GoldPanContent.GOLD_FLAKE)||stack.is(NewOreItems.SILVER_NUGGET);
    }

    static boolean eligible(InteractionHand hand,ItemStack stack,ItemStack off) {
        return hand==InteractionHand.MAIN_HAND&&reference(stack)&&(off.isEmpty()||off.is(GoldPanContent.HAND_LENS));
    }

    static boolean use(ItemStack stack,BlockState state,BlockPos pos,Player player,InteractionHand hand,BlockHitResult hit) {
        if(player==null||!eligible(hand,stack,player.getOffhandItem())) return false;
        if(player instanceof ServerPlayer server&&!server.isSpectator()&&!server.getCooldowns().isOnCooldown(stack)) {
            var seen=server.pick(server.blockInteractionRange(),1f,false);
            if(!HandLensItem.sees(pos,seen)||((BlockHitResult)seen).getDirection()!=hit.getDirection()) return true;
            var level=server.level();
            var result=compare(stack,state,pos,hit.getDirection(),journal(level,server.getOffhandItem()),
                    ()->level.getBlockEntity(pos));
            var line=SampleKnowledge.unknown(server,stack)||SampleKnowledge.unknown(server,result.metal())?null:result.line();
            FieldSurvey.feedback(server,pos,line,result.metal().isEmpty()?LensCue.Tier.NEUTRAL:LensCue.Tier.CLEAR);
            server.getCooldowns().addCooldown(stack,6);
        }
        return true;
    }

    static ItemStack journal(ServerLevel level,ItemStack off) {
        return level.dimension()==Level.OVERWORLD&&level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator
                ?off:ItemStack.EMPTY;
    }

    record Comparison(Component line,ItemStack metal) {
        Comparison(String key) {this(text(key),ItemStack.EMPTY);}
    }

    static Comparison compare(ItemStack stack,BlockState state,BlockPos pos,Direction face,ItemStack lens,
                             Supplier<BlockEntity> visible) {
        if(state.getValue(BlockStateProperties.DUSTED)==0) return new Comparison("brush");
        if(!(visible.get() instanceof BrushableBlockEntity bed)||bed.isRemoved()||!pos.equals(bed.getBlockPos())
                ||bed.getBlockState()!=state||bed.getHitDirection()!=face) return new Comparison("face");
        var find=bed.getItem();
        if(find.isEmpty()) return new Comparison("brush");
        boolean pale=stack.is(NewOreItems.SILVER_NUGGET);
        if(find.is(NewOreItems.SILVER_NUGGET))
            return new Comparison(silver(find,GildedBlock.River.copied(bed.components()),lens,pos,
                    text(pale?"silver":"paler")),find);
        if(!GoldPanning.gold(find.getItem())) return new Comparison("other");
        Component line=text(pale?"yellow":"gold");
        if(lens.is(GoldPanContent.HAND_LENS)) {
            var notes=FieldSurvey.read(lens);
            if(notes!=null&&(notes.second()==null||notes.river()))
                line=RiverSamples.compareBed(notes.river()?notes.second():notes.first(),new Sample(PAN_GOLD,pos),line);
        }
        return new Comparison(line,find);
    }

    // Called only after the pan has successfully consumed the bed. The payout might already have been revealed.
    static Component recovered(GildedBlock bed,ItemStack find,BlockPos pos,ItemStack lens,boolean copied) {
        return bed instanceof GildedBlock.River&&find.is(NewOreItems.SILVER_NUGGET)
                ?silver(find,copied,lens,pos,text("recovered")):null;
    }

    static Component silver(ItemStack find,boolean copied,ItemStack lens,BlockPos pos,Component line) {
        // A copied find still identifies the metal, but its new position says nothing about the river.
        if(copied) return find.getItemName();
        if(!lens.is(GoldPanContent.HAND_LENS)) return line;
        var sample=new Sample(BED_SILVER,pos);
        var notes=FieldSurvey.read(lens);
        // A first impression of gold flecks at this column is superseded by the exposed silver.
        // It cannot be used a second time to complete the survey.
        if(notes!=null&&notes.second()==null&&notes.first().clue()==FLECKS
                &&notes.first().within(pos.getX(),pos.getZ(),0)) {
            FieldSurvey.save(lens,new FieldSurvey.Notes(sample,null));
            return text("refined");
        }
        if(notes!=null&&(notes.second()==null||notes.river()))
            line=RiverSamples.compareBed(notes.river()?notes.second():notes.first(),sample,line);
        return FieldSurvey.logPan(lens,sample,line);
    }
}
