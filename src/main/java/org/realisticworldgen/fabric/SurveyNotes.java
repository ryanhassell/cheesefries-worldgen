package org.realisticworldgen.fabric;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import org.realisticworldgen.planet.HostOres;

/** A section through the purchased X at the time the table checked it. No field queries for ore. */
final class SurveyNotes {
    private SurveyNotes() {}
    static final String TAG=RealisticWorldgen.ID+":survey_note";
    static final String KEY="message."+RealisticWorldgen.ID+".survey_note.";
    static Component text(String key,Object... args) {return Component.translatable(KEY+key,args);}

    // Record the same interval as the table, never the exact buried depth. No new map ID or shared map ink.
    record Note(SurveyTable.Lead lead,int id,String rock,int top,int first,boolean uncertain) {
        Component detail() {return Component.translatable(OreTooltips.KEY_PREFIX+Identifier.parse(rock).getPath());}
        int high() {return top-first;}
        int low() {return first==0?top:high()-3;}
        CompoundTag tag() {
            var t=new CompoundTag();
            t.putInt("id",id);
            t.putInt("x",lead.x());
            t.putInt("z",lead.z());
            t.putString("rock",rock);
            t.putInt("surface",top);
            t.putInt("first",first);
            t.putBoolean("uncertain",uncertain);
            return t;
        }
        void write(ItemStack map) {
            CustomData.update(DataComponents.CUSTOM_DATA,map,t->t.put(TAG,tag()));
        }
    }

    static Note read(ItemStack map,SurveyTable.Lead lead) {
        if(lead==null) return null;
        var data=map.get(DataComponents.CUSTOM_DATA);
        var id=map.get(DataComponents.MAP_ID);
        if(data==null||id==null) return null;
        var t=data.copyTag().getCompoundOrEmpty(TAG);
        int top=t.getIntOr("surface",Integer.MAX_VALUE),first=t.getIntOr("first",-1);
        String rock=t.getStringOr("rock","");
        if(top<DimensionType.MIN_Y||top>DimensionType.MAX_Y||first<0||first>MineralSurvey.DEPTH
                ||first!=0&&first%4!=1||HostOres.oreOf(rock)!=lead.ore()) return null;
        var note=new Note(lead,id.id(),rock,top,first,t.getBooleanOr("uncertain",false));
        return t.equals(note.tag())?note:null;
    }

    /** Only a fresh, local, loaded recheck may flag an old result. Keep the historical label. */
    static void unconfirmed(ItemStack map,SurveyTable.Lead lead) {
        var old=read(map,lead);
        if(old!=null&&!old.uncertain)
            new Note(lead,old.id,old.rock,old.top,old.first,true).write(map);
    }

    static boolean writing(InteractionHand hand,ItemStack offhand,boolean spectator) {
        return hand==InteractionHand.MAIN_HAND&&!spectator&&offhand.is(GoldPanContent.HAND_LENS);
    }

    static Component save(ItemStack map,SurveyTable.Lead lead,SurveyTable.Sample sample,Component label) {
        String rock=BuiltInRegistries.BLOCK.getKey(sample.rock()).toString();
        new Note(lead,map.get(DataComponents.MAP_ID).id(),rock,sample.top(),sample.first(),false).write(map);
        int first=sample.first();
        return first==0?text("saved_surface",label):text("saved",label,first,first+3);
    }

    static void tooltip(ItemStack map,List<Component> lines) {
        var lead=SurveyTable.lead(map);
        if(lead==null) return;
        if(PanChart.hasPanClue(lead.ore()))
            lines.add(1,PanChart.text("tip").copy().withStyle(ChatFormatting.GRAY));
        var note=read(map,lead);
        if(note==null) {
            lines.add(1,text("how").copy().withStyle(ChatFormatting.GRAY));
            return;
        }
        var detail=note.detail();
        lines.add(1,text("rock",detail).copy().withStyle(ChatFormatting.AQUA));
        lines.add(2,(note.first==0?text("exposed"):text("depth",note.first,note.first+3))
                .copy().withStyle(ChatFormatting.GRAY));
        lines.add(3,text(note.uncertain?"uncertain":"field").copy()
                .withStyle(note.uncertain?ChatFormatting.YELLOW:ChatFormatting.GRAY));
    }

    static Component compare(Note note,BlockPos feet,MapItemSavedData paper) {
        if(!SurveyTable.supported(note.lead,paper)) return text("unsupported");
        if(note.uncertain) return text("uncertain");
        if(!SurveyTable.near(feet,note.lead)) return text("near");
        boolean at=feet.getX()==note.lead.x()&&feet.getZ()==note.lead.z();
        return text(feet.getY()>note.high()?"above":feet.getY()<note.low()?"below":"level",text(at?"at":"off"));
    }

    // Ordinary Use in air. A specimen hit, sneak observations and the sky-clear gesture keep priority.
    static InteractionResult use(Player player,InteractionHand hand,ItemStack lens) {
        if(hand!=InteractionHand.MAIN_HAND||player.isUsingItem()||player.isSpectator()
                ||player.getCooldowns().isOnCooldown(lens)) return InteractionResult.PASS;
        var map=player.getOffhandItem();
        var note=read(map,SurveyTable.lead(map));
        if(note==null) return InteractionResult.PASS;
        if(player instanceof ServerPlayer server) {
            var level=server.level();
            var paper=level.dimension()==Level.OVERWORLD&&level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator
                    ?MapItem.getSavedData(map,level):null;
            server.sendOverlayMessage(compare(note,server.blockPosition(),paper));
            server.getCooldowns().addCooldown(lens,12);
        }
        return InteractionResult.SUCCESS;
    }
}
