package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.fabric.FieldSurvey.Clue;
import org.realisticworldgen.fabric.FieldSurvey.Kind;
import org.realisticworldgen.fabric.FieldSurvey.Sample;

/** Compare visible wet jade piles. Flooded hillside stones cannot establish a river or a source. */
final class JadeTrail {
    private JadeTrail() {}

    static Clue stone(BlockState state) {
        if(!state.getValue(OreFloatBlock.WATERLOGGED)) return Clue.JADE;
        return state.getValue(OreFloatBlock.PIECES)==1?Clue.COBBLE:Clue.CLUSTER;
    }

    static boolean jade(Clue c) {return c==Clue.JADE||c.kind==Kind.COBBLE;}

    // Keep one river clue. A larger pile is useful evidence but cannot complete the comparison.
    static Component follow(ItemStack lens,Sample first,Sample next) {
        if(!first.within(next.x(),next.z(),JadeCobble.RANGE)) return FieldSurvey.text("apart");
        long dx=(long)first.x()-next.x(),dz=(long)first.z()-next.z();
        if(dx*dx+dz*dz<64) return FieldSurvey.text("repeat");
        if(first.clue()==Clue.CLUSTER&&next.clue()==Clue.COBBLE) return FieldSurvey.text("jade.earlier");
        FieldSurvey.save(lens,new FieldSurvey.Notes(next,null));
        return FieldSurvey.text(first.clue()==next.clue()?"jade.similar":"jade.later");
    }

    static boolean accepts(ItemStack lens,ItemStack other,BlockState state) {
        if(!other.isEmpty()||!state.is(OphioliteContent.SERPENTINITE)) return false;
        var notes=FieldSurvey.read(lens);
        return notes!=null&&notes.second()==null&&jade(notes.first().clue());
    }

    // Invoked only where the ordinary lens, map and pipe study would pass through.
    static boolean eligible(UseOnContext context,Player player,BlockState state) {
        return context.getHand()==InteractionHand.MAIN_HAND&&player.isShiftKeyDown()
                &&accepts(context.getItemInHand(),player.getOffhandItem(),state);
    }

    static Component bank(ServerPlayer player,ItemStack lens,BlockPos pos) {
        var level=player.level();
        if(level.dimension()!=Level.OVERWORLD||!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator))
            return FieldSurvey.text("unsupported");
        return FieldSurvey.record(lens,new Sample(Clue.SERPENTINITE,pos));
    }
}
