package org.realisticworldgen.fabric;

import java.util.EnumSet;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import org.realisticworldgen.fabric.FieldSurvey.Kind;
import org.realisticworldgen.planet.Deposits.Ore;

/** Compare two records at the table. An overlap never proves that the signs came from the mapped body. */
final class PanChart {
    private PanChart() {}
    static final String KEY="message."+RealisticWorldgen.ID+".pan_chart.";
    static Component text(String key,Object... args) {return Component.translatable(KEY+key,args);}

    private static final EnumSet<Ore> PAN_ORES=EnumSet.noneOf(Ore.class);
    static {
        for(var clue:FieldSurvey.Clue.values()) if(clue.kind==Kind.PAN) PAN_ORES.add(clue.ore);
    }
    static boolean hasPanClue(Ore ore) {return PAN_ORES.contains(ore);}

    // Cave readings also require a vertical match. The chart carries no exact specimen height.
    static boolean landPair(FieldSurvey.Notes notes) {
        if(notes==null||notes.second()==null) return false;
        var a=notes.first();var b=notes.second();
        return !a.drip()&&!b.drip()&&a.clue().kind!=Kind.PAN&&b.clue().kind!=Kind.PAN
                &&MineralSurvey.District.forOre(notes.target())!=null;
    }

    // Orient the recorded survey anchor relative to the ink, never to unseen ore or the player's feet.
    private static Component land(FieldSurvey.Notes notes,SurveyTable.Lead lead,SurveyNotes.Note note) {
        if(notes.target()!=lead.ore())
            return text("land_other",ProspectingMap.mineral(notes.target()),ProspectingMap.mineral(lead.ore()));
        var anchor=notes.anchor();
        if(!notes.local(new BlockPos(lead.x(),0,lead.z()))) return text("land_far",anchor.label());
        int dx=anchor.x()-lead.x(),dz=anchor.z()-lead.z();
        var where=dx==0&&dz==0?text("land_at",anchor.label()):text("land_side",anchor.label(),
                Component.translatable(SalmonReading.KEY+PlanetCommands.direction(dx,dz)));
        if(note==null) return text("land_check",where);
        return text(note.first()==0?"land_surface":"land_buried",where);
    }

    // Reverse the hands used to write a section. Never call SurveyTable.check or edit either stack.
    static boolean use(ItemStack lens,Player player,InteractionHand hand) {
        if(hand!=InteractionHand.MAIN_HAND||!(lens.getItem() instanceof HandLensItem)
                ||player==null||player.isSpectator()||player.isShiftKeyDown()) return false;
        var map=player.getOffhandItem();
        var lead=SurveyTable.lead(map);
        if(lead==null) return false;
        if(player instanceof ServerPlayer server&&!server.getCooldowns().isOnCooldown(lens)) {
            var level=server.level();
            var paper=level.dimension()==Level.OVERWORLD&&level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator
                    ?MapItem.getSavedData(map,level):null;
            server.sendOverlayMessage(compare(lens,map,lead,paper));
            server.getCooldowns().addCooldown(lens,SurveyTable.COOLDOWN);
        }
        return true;
    }

    static Component compare(ItemStack lens,ItemStack map,SurveyTable.Lead lead,MapItemSavedData paper) {
        if(lead==null||!SurveyTable.supported(lead,paper)) return SurveyNotes.text("unsupported");
        var note=SurveyNotes.read(map,lead);
        if(note!=null&&note.uncertain()) return SurveyNotes.text("uncertain");
        var notes=FieldSurvey.read(lens);
        if(landPair(notes)) return land(notes,lead,note);
        var pan=notes==null?null:notes.first();
        if(pan!=null&&pan.clue().kind!=Kind.PAN) pan=notes.second();
        if(pan==null||pan.clue().kind!=Kind.PAN) {
            if(!hasPanClue(lead.ore())) return SurveyNotes.text(note==null?"how":"field");
            return text(notes==null?"start":"land");
        }

        var mineral=pan.clue().ore;
        if(mineral!=lead.ore()) {
            if(mineral==Ore.GOLD&&lead.ore()==Ore.SILVER||mineral==Ore.SILVER&&lead.ore()==Ore.GOLD)
                return text("calcite",ProspectingMap.mineral(lead.ore()));
            return text("other",ProspectingMap.mineral(mineral),ProspectingMap.mineral(lead.ore()));
        }
        if(notes.second()==null) {
            if(!pan.within(lead.x(),lead.z(),FieldSurvey.PAN_SPAN)) return text("distant");
            return text("one",ProspectingMap.mineral(mineral));
        }

        // Pan pairs and pan + bank pairs use the same horizontal acceptance test as the final
        // exposed-ore click. No stored depth, terrain query, or second clue inferred from a map.
        if(!notes.local(new BlockPos(lead.x(),0,lead.z()))) {
            if(!notes.river()) return text("bank");
            return text(notes.sorting()!=0?"coarse":"latest");
        }
        if(note==null) return text("check");
        return text(note.first()==0?"surface":"buried",note.detail());
    }
}
