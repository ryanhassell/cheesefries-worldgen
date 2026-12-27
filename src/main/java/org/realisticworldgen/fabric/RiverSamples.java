package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.fabric.FieldSurvey.Clue;
import org.realisticworldgen.fabric.FieldSurvey.Notes;
import org.realisticworldgen.fabric.FieldSurvey.Sample;
import org.realisticworldgen.planet.RockFamily;

/** Compare grains from a completed pan with another pan or a visible outcrop.
 *  Neither the rock's origin nor the catchment of an unsampled branch can be inferred here. */
final class RiverSamples {
    private RiverSamples() {}

    static Sample crystal(BlockPos pos,StreamCorundum.Sign sign,ItemStack find) {
        if(sign.gem==null) return null;
        if(sign.recovered ? !sign.gem.matches(find) : !find.isEmpty()) return null;
        return new Sample(sign.gem==StreamCorundum.Gem.RUBY?Clue.PAN_RUBY:Clue.PAN_SAPPHIRE,pos);
    }

    static Sample platinum(BlockPos pos,StreamPlatinum.Sign sign,ItemStack find) {
        boolean seen=switch(sign) {
            case TRACE -> find.isEmpty();
            case NUGGET -> !find.isEmpty()&&find.is(NewOreItems.PLATINUM_NUGGET);
            default -> false;
        };
        return seen?new Sample(Clue.PAN_PLATINUM,pos):null;
    }

    // Same spacing as two agreeing pans. Different colours never replace either prior observation.
    private static boolean spaced(Sample earlier,Sample next) {
        if(!earlier.within(next.x(),next.z(),192)) return false;
        long dx=(long)earlier.x()-next.x(),dz=(long)earlier.z()-next.z();
        return dx*dx+dz*dz>=64;
    }

    // Reserve the cross-metal comparison for a gilded find. A plain pan keeps its grain description.
    static Component compareBed(Sample earlier,Sample next,Component ordinary) {
        if(!spaced(earlier,next)) return ordinary;
        if((earlier.clue()==Clue.BED_SILVER||earlier.clue()==Clue.PAN_SILVER)&&next.clue()==Clue.PAN_GOLD)
            return GildedFind.text("earlier");
        if(earlier.clue()==Clue.PAN_GOLD&&next.clue()==Clue.BED_SILVER)
            return GildedFind.text("later");
        return ordinary;
    }

    static Component contrast(Sample earlier,Sample next,Component ordinary) {
        if(!spaced(earlier,next)) return ordinary;
        if(earlier.clue()==Clue.PAN_RUBY&&next.clue()==Clue.PAN_SAPPHIRE) return FieldSurvey.text("red_blue");
        if(earlier.clue()==Clue.PAN_SAPPHIRE&&next.clue()==Clue.PAN_RUBY) return FieldSurvey.text("blue_red");
        return ordinary;
    }

    static Clue rock(BlockState state) {
        if(state.is(Blocks.BASALT)||state.is(Blocks.SMOOTH_BASALT)) return Clue.BASALT;
        if(state.is(RockContent.rock(RockFamily.MARBLE))) return Clue.MARBLE;
        if(state.is(OphioliteContent.PERIDOTITE)||state.is(OphioliteContent.SERPENTINITE)) return Clue.ULTRAMAFIC;
        return null;
    }

    static Sample active(Notes notes) {
        if(notes==null||notes.second()!=null&&!notes.river()) return null;
        var latest=notes.second()==null?notes.first():notes.second();
        return switch(latest.clue()) {
            case PAN_RUBY,PAN_SAPPHIRE,PAN_PLATINUM -> latest;
            default -> null;
        };
    }

    static Component compare(ItemStack lens,BlockPos pos,BlockState state,boolean write) {
        if(!lens.is(GoldPanContent.HAND_LENS)) return null;
        var pan=active(FieldSurvey.read(lens));
        if(pan==null) return null;
        var clue=rock(state);
        if(clue==null) return null;
        if(!pan.within(pos.getX(),pos.getZ(),192)) return FieldSurvey.text("apart");
        if(pan.clue().ore!=clue.ore) return FieldSurvey.text("other."+pan.clue().ore.id());
        if(!write) return FieldSurvey.text("seek."+clue.ore.id());
        return FieldSurvey.record(lens,new Sample(clue,pos));
    }

    /** Only a failed ordinary pan start can get here. The pan stays idle and costs no durability. */
    static InteractionResult tryRock(UseOnContext context) {
        var player=context.getPlayer();
        if(player==null||!player.isAlive()||!player.isShiftKeyDown()||player.isUsingItem()||player.isSpectator()
                ||context.getHand()!=InteractionHand.MAIN_HAND||context.getLevel().dimension()!=Level.OVERWORLD)
            return InteractionResult.PASS;
        var lens=player.getOffhandItem();
        if(!lens.is(GoldPanContent.HAND_LENS)||player.getCooldowns().isOnCooldown(lens)) return InteractionResult.PASS;
        var pos=context.getClickedPos();
        if(player instanceof ServerPlayer server) {
            if(!(server.level().getChunkSource().getGenerator() instanceof PlanetChunkGenerator))
                return InteractionResult.PASS;
            var hit=LensCue.first(pos,server.pick(server.blockInteractionRange(),1f,false));
            if(hit==null) return InteractionResult.PASS;
            var line=compare(lens,pos,server.level().getBlockState(pos),true);
            if(line==null) return InteractionResult.PASS;
            LensCue.emit(server,hit,HandLensItem.comparison(line,LensCue.Tier.NEUTRAL));
            server.getCooldowns().addCooldown(lens,12);
        } else if(compare(lens,pos,context.getLevel().getBlockState(pos),false)==null) return InteractionResult.PASS;
        return InteractionResult.SUCCESS;
    }
}
