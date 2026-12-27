package org.realisticworldgen.fabric;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.Deposits.Ore;
import org.realisticworldgen.fabric.FieldSurvey.Clue;
import org.realisticworldgen.fabric.ProspectorGuide.Entry;

/** A fired brick can hold one field rubbing. The visible fragment supplies the identification.
 *  Similar streaks and scratches by themselves do not identify the mineral. */
final class StreakTesting {
    private StreakTesting() {}
    static final String TAG=RealisticWorldgen.ID+":float_rubbing";
    static final String KEY="streak."+RealisticWorldgen.ID+".";

    static Component text(String key,Object... args) {return Component.translatable(KEY+key,args);}

    static Entry entry(Ore ore) {
        if(ore==null||!HillsideFloat.carries(ore)) return null;
        for(var e:ProspectorGuide.ALL) if(e.ore==ore) return e;
        return null;
    }

    static Entry sample(ItemStack stack) {
        if(!stack.is(Items.BRICK)) return null;
        var data=stack.get(DataComponents.CUSTOM_DATA);
        if(data==null) return null;
        var id=data.copyTag().getStringOr(TAG,"");
        for(var e:ProspectorGuide.ALL)
            if(HillsideFloat.carries(e.ore)&&e.ore.id().equals(id)) return e;
        return null;
    }

    static Component reading(Entry e) {return text("read."+e.ore.id());}
    static Component title(Entry e) {return text("title",e.nameLabel());}

    private static String surfaceTip(Entry mark) {
        return switch(mark) {
            case LEAD,ZINC -> "surface.violet";
            case GOLD,SILVER,IRON,TIN -> "surface.rust";
            case COPPER -> "surface.copper";
            case PLATINUM,JADE -> "surface.alyssum";
            default -> null;
        };
    }

    // A rubbing travels. Compare the visible sign only, without treating the brick as a local survey point.
    static Component compare(ItemStack brick,Clue clue,Component ordinary) {
        if(clue==null||brick.getCount()!=1) return ordinary;
        var mark=sample(brick);
        if(mark==null) return ordinary;
        if(clue==Clue.VIOLET||clue==Clue.ALYSSUM||clue==Clue.FLOWER)
            return clue.supports(mark.ore)?text("wild."+mark.ore.id()):ordinary;
        if(clue.kind!=FieldSurvey.Kind.RUST&&clue!=Clue.STAIN) return ordinary;
        if(clue.supports(mark.ore)) return text("fits",mark.nameLabel(),mark.hint());
        if(clue==Clue.STAIN||OxideRockBlock.Boxwork.of(mark.ore)==OxideRockBlock.Boxwork.PLAIN) return ordinary;
        var sign=ProspectingMap.mineral(clue.ore);
        if(clue==Clue.WIRY&&mark==Entry.GOLD||clue==Clue.FLAKY&&mark==Entry.SILVER)
            return text("vein",sign,mark.nameLabel());
        if(clue==Clue.CUBIC&&mark==Entry.ZINC||clue==Clue.SPONGY&&mark==Entry.LEAD)
            return text("pod",sign,mark.nameLabel());
        return text("unlike",sign,mark.nameLabel());
    }

    static void tooltip(ItemStack stack,List<Component> lines) {
        var mark=sample(stack);
        if(mark==null) {
            lines.add(1,text("use").copy().withStyle(ChatFormatting.GRAY));
            return;
        }
        lines.add(1,reading(mark).copy().withStyle(ChatFormatting.YELLOW));
        var study=mark!=Entry.EMERALD?text("study"):PegmatiteStudy.line(
                PegmatiteStudy.mark(stack)==null?"use":"next");
        lines.add(2,study.copy().withStyle(ChatFormatting.GRAY));
        lines.add(3,text("clean").copy().withStyle(ChatFormatting.GRAY));
        var tip=surfaceTip(mark);
        if(tip!=null&&stack.getCount()==1) lines.add(4,text(tip).copy().withStyle(ChatFormatting.GRAY));
        if(HillsideStudy.of(mark.ore)!=null) {
            lines.add(4,text("first").copy().withStyle(ChatFormatting.GRAY));
            lines.add(5,text("outcrop."+mark.ore.id()).copy().withStyle(ChatFormatting.AQUA));
        }
    }

    record Result(Component line,ItemStack replacement) {}
    static Result keep(Component message) {return new Result(message,ItemStack.EMPTY);}

    // Never split a stack, replace a marked specimen or repurpose a customized brick.
    static Result rub(ItemStack brick,Ore ore) {
        if(ore==Ore.URANIUM) return keep(text("uranium"));
        var next=entry(ore);
        if(next==null) return keep(text("plain"));
        var label=reading(next);
        var old=sample(brick);
        if(old!=null) return keep(old==next?text("same",label):text("compare",label,old.nameLabel()));
        if(!brick.is(Items.BRICK)||brick.getCount()!=1||!brick.getComponentsPatch().isEmpty())
            return keep(text("single",label));
        var copy=brick.copy();
        CustomData.update(DataComponents.CUSTOM_DATA,copy,t->t.putString(TAG,ore.id()));
        copy.set(DataComponents.ITEM_NAME,title(next));
        return new Result(text("saved",label),copy);
    }

    static Result clean(ItemStack brick) {
        var old=sample(brick);
        if(old==null) return keep(text("plain"));
        if(brick.getCount()!=1) return keep(text("split"));
        var copy=brick.copy();
        CustomData.update(DataComponents.CUSTOM_DATA,copy,t->{
            t.remove(TAG);
            if(old==Entry.EMERALD) t.remove(PegmatiteStudy.TAG);
        });
        if(title(old).equals(copy.get(DataComponents.ITEM_NAME)))
            copy.set(DataComponents.ITEM_NAME,Items.BRICK.getDefaultInstance().get(DataComponents.ITEM_NAME));
        return new Result(text("cleared"),copy);
    }

    static Result test(ItemStack brick,BlockState state) {
        var block=state.getBlock();
        if(block instanceof LoosePebblesBlock) return clean(brick);
        if(block instanceof OreFloatBlock) {
            for(var ore:Ore.values()) if(block==OreFloatBlock.of(ore)) return rub(brick,ore);
        }
        // These are controls. A red mark in itself never becomes an iron sample for the table.
        if(block instanceof OxideRockBlock) return keep(text("oxide"));
        if(block==JaspiliteContent.JASPILITE) return keep(text("jaspilite"));
        return keep(text("plain"));
    }

    /** Dispatched by the four existing specimen blocks. Preserve ordinary behavior for all other items. */
    static boolean use(ItemStack stack,BlockState state,BlockPos pos,Player player,InteractionHand hand) {
        if(hand!=InteractionHand.MAIN_HAND||!stack.is(Items.BRICK)) return false;
        if(player instanceof ServerPlayer server) {
            if(server.isSpectator()||server.isUsingItem()||server.getCooldowns().isOnCooldown(stack)
                    ||!HandLensItem.sees(pos,server.pick(server.blockInteractionRange(),1f,false))) return true;
            var result=test(stack,state);
            var line=result.line;
            boolean rubbed=!result.replacement.isEmpty()&&state.getBlock() instanceof OreFloatBlock;
            if(!result.replacement.isEmpty()) {
                server.setItemInHand(hand,result.replacement);
                if(rubbed)
                    line=HillsideStudy.log(server,pos,state,result.replacement,line);
            }
            FieldSurvey.feedback(server,pos,line,rubbed?LensCue.Tier.CLEAR:LensCue.Tier.NEUTRAL);
            server.getCooldowns().addCooldown(stack,10);
        }
        return true;
    }
}
