package org.realisticworldgen.fabric;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.minecraft.world.phys.HitResult;
import org.realisticworldgen.planet.CubeAtlas;
import org.realisticworldgen.planet.HostOres;
import org.realisticworldgen.planet.PlanetConfig;

/** A section through the purchased X at the time the table checked it. No field queries for ore. */
public final class SurveyNotes {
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

    /** Locking creates a new map ID for the same paper. Never accept an ID mismatch on read. */
    public static void lock(ItemStack chart,ServerLevel level,Runnable vanilla) {
        var lead=SurveyTable.lead(chart);
        var note=read(chart,lead);
        vanilla.run();
        if(note==null||!lead.equals(SurveyTable.lead(chart))) return;
        int id=chart.get(DataComponents.MAP_ID).id();
        if(id==note.id) return;
        var paper=MapItem.getSavedData(chart,level);
        if(paper==null||!paper.locked||!SurveyTable.supported(lead,paper)) return;
        new Note(lead,id,note.rock,note.top,note.first,note.uncertain).write(chart);
    }

    /** Only a fresh, local, loaded recheck may flag an old result. Keep the historical label. */
    static void unconfirmed(ItemStack map,SurveyTable.Lead lead) {
        var old=read(map,lead);
        if(old!=null&&!old.uncertain)
            new Note(lead,old.id,old.rock,old.top,old.first,true).write(map);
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
        var note=read(map,lead);
        if(note==null) lines.add(1,text("how").copy().withStyle(ChatFormatting.GRAY));
        if(PanChart.hasPanClue(lead.ore()))
            lines.add(1,PanChart.text("tip").copy().withStyle(ChatFormatting.GRAY));
        if(note==null) {
            lines.add(1,text("follow").copy().withStyle(ChatFormatting.GRAY));
            return;
        }
        var detail=note.detail();
        lines.add(1,text("rock",detail).copy().withStyle(ChatFormatting.AQUA));
        lines.add(2,(note.first==0?text("exposed"):text("depth",note.first,note.first+3))
                .copy().withStyle(ChatFormatting.GRAY));
        lines.add(3,text(note.uncertain?"uncertain":"field").copy()
                .withStyle(note.uncertain?ChatFormatting.YELLOW:ChatFormatting.GRAY));
    }

    private static Component bearing(double dx,double dz) {
        return Component.translatable(SalmonReading.KEY+PlanetCommands.direction(dx,dz));
    }

    /** Follow only the ink on the purchased chart. A recorded band remains local to the actual X. */
    static Component compare(ItemStack map,SurveyTable.Lead lead,BlockPos feet,MapItemSavedData paper,PlanetConfig planet) {
        if(lead==null||planet==null||!SurveyTable.supported(lead,paper)) return text("unsupported");
        var note=read(map,lead);
        if(note!=null&&note.uncertain) return text("uncertain");

        int side=planet.side();
        if(planet.topology()==PlanetConfig.Topology.CUBE) {
            int face=CubeAtlas.faceAt(side,lead.x()+.5,lead.z()+.5);
            if(face<0) return text("unsupported");
            if(face!=CubeAtlas.faceAt(side,feet.getX()+.5,feet.getZ()+.5)) return text("face");
        } else if(planet.topology()==PlanetConfig.Topology.WRAPPED) {
            // A repeated image may be only a block away but is not the column the table checks.
            // Cross one seam at a time, then take a fresh bearing after the transfer.
            if(PlanetWrapping.wrap(lead.x()+.5,side)!=lead.x()+.5||PlanetWrapping.wrap(lead.z()+.5,side)!=lead.z()+.5)
                return text("unsupported");
            int sx=PlanetCommands.imageShift(lead.x(),feet.getX(),side);
            int sz=PlanetCommands.imageShift(lead.z(),feet.getZ(),side);
            if(sx!=0||sz!=0) return text("edge",bearing(sx,sx==0?sz:0));
        }
        double dx=(double)lead.x()-feet.getX(),dz=(double)lead.z()-feet.getZ();
        Component mark;
        if(dx==0&&dz==0) mark=text("at");
        else if(Math.abs(dx)<=1&&Math.abs(dz)<=1) mark=text("step",bearing(dx,dz));
        else mark=text("off",bearing(dx,dz),(int)Math.ceil(Math.hypot(dx,dz)));
        if(!SurveyTable.near(feet,lead)) return mark;
        if(note==null) return text("near",mark);
        return text(feet.getY()>note.high()?"above":feet.getY()<note.low()?"below":"level",mark);
    }

    // Ordinary Use in air. A specimen hit, sneak observations and the sky-clear gesture keep priority.
    static InteractionResult use(Player player,InteractionHand hand,ItemStack lens) {
        if(hand!=InteractionHand.MAIN_HAND||player.isUsingItem()||player.isSpectator()||!player.isAlive()
                ||player.getCooldowns().isOnCooldown(lens)) return InteractionResult.PASS;
        var map=player.getOffhandItem();
        var lead=SurveyTable.lead(map);
        if(lead==null||player.pick(player.blockInteractionRange(),1f,false).getType()!=HitResult.Type.MISS)
            return InteractionResult.PASS;
        // There is no visible face on a miss. Keep gesture priority and timing without a readout.
        if(player instanceof ServerPlayer server) server.getCooldowns().addCooldown(lens,12);
        return InteractionResult.SUCCESS;
    }
}
