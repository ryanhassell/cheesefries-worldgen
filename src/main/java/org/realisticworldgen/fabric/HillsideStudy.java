package org.realisticworldgen.fabric;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemCooldowns;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.fabric.FieldSurvey.Clue;
import org.realisticworldgen.fabric.FieldSurvey.Notes;
import org.realisticworldgen.fabric.FieldSurvey.Sample;
import org.realisticworldgen.planet.Deposits.Ore;
import org.realisticworldgen.planet.HostOres;

/** A rubbing identifies the mineral. Only the lens carries the location, and only exposed ore can finish. */
enum HillsideStudy {
    RUBY(Clue.RUBY,Clue.RUBY_MARBLE),
    SAPPHIRE(Clue.SAPPHIRE,Clue.SAPPHIRE_BASALT),
    PLATINUM(Clue.PLATINUM,Clue.PLATINUM_REEF);

    static final int SPAN=32;
    private static final List<HillsideStudy> ALL=List.of(values());
    final Clue loose,host;

    HillsideStudy(Clue loose,Clue host) {this.loose=loose;this.host=host;}

    static HillsideStudy of(Ore ore) {
        for(var study:ALL) if(study.loose.ore==ore) return study;
        return null;
    }

    private static HillsideStudy rubbing(ItemStack brick) {
        if(brick.getCount()!=1) return null;
        var mark=StreakTesting.sample(brick);
        return mark==null?null:of(mark.ore);
    }

    // Called only for a fresh, successful rubbing on visible float. Never write over an unknown lens format.
    static Component log(ServerPlayer player,BlockPos pos,BlockState pile,ItemStack brick,Component ordinary) {
        var lens=player.getOffhandItem();
        if(!(lens.getItem() instanceof HandLensItem)
                ||player.level().dimension()!=Level.OVERWORLD
                ||!(player.level().getChunkSource().getGenerator() instanceof PlanetChunkGenerator)) return ordinary;
        var line=start(lens,pos,brick,player.getCooldowns(),pile);
        return line==null?ordinary:line;
    }

    static Component start(ItemStack lens,BlockPos pos,ItemStack brick,ItemCooldowns cooldowns) {
        return start(lens,pos,brick,cooldowns,null);
    }

    static Component start(ItemStack lens,BlockPos pos,ItemStack brick,ItemCooldowns cooldowns,BlockState pile) {
        var study=rubbing(brick);
        var data=lens.get(DataComponents.CUSTOM_DATA);
        if(study==null||data!=null&&data.copyTag().contains(FieldSurvey.TAG)) return null;
        // The brick already has its mark. Let the lens finish cooling before a direct look at the pile.
        if(cooldowns.isOnCooldown(lens)) return StreakTesting.text("recover");
        FieldSurvey.record(lens,new Sample(study.loose,pos,pile));
        cooldowns.addCooldown(lens,12);
        return StreakTesting.text("logged."+study.loose.ore.id());
    }

    // A known but wrong rock goes through FieldSurvey.conflict for the existing corrective reading.
    static Clue outcrop(Notes notes,ItemStack brick,String rock) {
        if(notes==null||notes.second()!=null) return null;
        var study=rubbing(brick);
        if(study==null||notes.first().clue()!=study.loose) return null;
        for(var candidate:ALL) if(HostOres.id(candidate.loose.ore,rock)!=null) return candidate.host;
        return null;
    }
}
