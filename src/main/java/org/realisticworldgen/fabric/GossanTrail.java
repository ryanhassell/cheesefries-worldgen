package org.realisticworldgen.fabric;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import org.realisticworldgen.fabric.FieldSurvey.Clue;

/** A loose stain identifies the metal, never the locality. Retrace only the
 * player's own two surface observations, in the order the lens recorded them. */
final class GossanTrail {
    private GossanTrail() {}
    private static final String KEY="menu."+RealisticWorldgen.ID+".prospector.gossan.";

    static boolean stain(ItemStack stack) {
        return stack.getItem() instanceof BlockItem && stain(BuiltInRegistries.ITEM.getKey(stack.getItem()));
    }

    static boolean stain(Identifier id) {
        return id!=null&&id.getNamespace().equals(RealisticWorldgen.ID)
                &&(id.getPath().equals("gossan_green")||id.getPath().equals("gossan_blue"));
    }

    private static Component text(String key,Object... args) {return Component.translatable(KEY+key,args);}

    private static Component step(int delta,String negative,String positive) {
        return text("step",Math.abs(delta),Component.translatable(SalmonReading.KEY+(delta<0?negative:positive)));
    }

    private static boolean companion(Clue clue) {return clue==Clue.COPPER||clue==Clue.FLOWER;}

    static Component read(ItemStack lens) {
        var notes=FieldSurvey.read(lens); // Revalidates distinct columns and the 80-block radius.
        if(notes==null) return text("start");
        var a=notes.first();
        var b=notes.second();
        if(b==null) {
            if(a.clue()==Clue.STAIN) return text("seek_sign");
            if(companion(a.clue())) return text("seek_stain");
            return text("other");
        }
        if(!(a.clue()==Clue.STAIN&&companion(b.clue())||b.clue()==Clue.STAIN&&companion(a.clue())))
            return text("other");
        // These are horizontal offsets between notes. Never point from the table
        // or project a location for the sample, the player or an unseen vein.
        int dx=b.x()-a.x(),dz=b.z()-a.z();
        var way=dx==0?step(dz,"north","south"):dz==0?step(dx,"west","east")
                :text("legs",step(dx,"west","east"),step(dz,"north","south"));
        return text("route",a.label(),b.label(),way);
    }
}
