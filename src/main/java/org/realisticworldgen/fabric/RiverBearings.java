package org.realisticworldgen.fabric;

import java.util.function.IntPredicate;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.fabric.FieldSurvey.Kind;
import org.realisticworldgen.fabric.FieldSurvey.Notes;
import org.realisticworldgen.planet.PanAction;
import org.realisticworldgen.planet.RiverFlowSample;

/** Compare the visible channel with the player's own samples. A bearing never identifies a feeding branch. */
final class RiverBearings {
    private RiverBearings() {}
    static final String KEY=FieldSurvey.KEY+"bearing.";

    static boolean active(Notes notes) {
        return notes!=null&&notes.first().clue().kind==Kind.PAN&&(notes.second()==null||notes.river());
    }

    static boolean equipped(InteractionHand hand,ItemStack off,boolean crouching,boolean spectator) {
        return hand==InteractionHand.MAIN_HAND&&!crouching&&!spectator&&off.is(Items.COMPASS);
    }

    static Notes route(UseOnContext context,Player player,BlockState state) {
        if(!equipped(context.getHand(),player.getOffhandItem(),player.isShiftKeyDown(),player.isSpectator())) return null;
        return route(context.getItemInHand(),state.is(GoldPanContent.PANNABLE)||state.getBlock() instanceof GildedBlock);
    }

    static Notes route(ItemStack lens,boolean sediment) {
        var notes=sediment?FieldSurvey.read(lens):null;
        return active(notes)?notes:null;
    }

    static Component inspect(ServerLevel level,BlockPos bed,Notes notes) {
        if(level.dimension()!=Level.OVERWORLD||!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator))
            return FieldSurvey.text("unsupported");
        int x=bed.getX(),z=bed.getZ();
        var chunk=level.getChunkSource().getChunkNow(x>>4,z>>4);
        if(chunk==null) return text("quiet");
        return read(notes,bed,n->SalmonRun.swimWater(chunk.getBlockState(bed.above(n))),
                ()->RiverFlow.sample(level,x,bed.getY()+1,z));
    }

    static Component text(String key,Object... args) {return Component.translatable(KEY+key,args);}
    private static Component compass(double dx,double dz) {
        return Component.translatable(SalmonReading.KEY+PlanetCommands.direction(dx,dz));
    }

    // A river garnet is a pipe indicator, separate from the hillside garnet survey.
    // Give a direction for this current only. A loose garnet cannot trigger the reading.
    static Component pyrope(StreamGarnet.Sign sign,ItemStack off,boolean allowed,BlockPos bed,
                            IntPredicate water,Supplier<RiverFlowSample> current,Component ordinary) {
        if(sign!=StreamGarnet.Sign.TRACE&&sign!=StreamGarnet.Sign.GEM) return ordinary;
        var up=panUpstream(off,allowed,bed,water,current);
        return up==null?ordinary:Component.translatable(sign.key()+".upstream",up);
    }

    // The current above this pan, never a bearing to a deposit or a branch at the next fork.
    static Component panUpstream(ItemStack off,boolean allowed,BlockPos bed,IntPredicate water,
                                 Supplier<RiverFlowSample> current) {
        if(!allowed||!off.is(Items.COMPASS)) return null;
        int depth=PanAction.waterAbove(water);
        if(depth<PanAction.MIN_WATER||depth>PanAction.MAX_WATER) return null;
        return upstreamAt(bed,depth,current.get());
    }

    private static Component upstreamAt(BlockPos bed,int depth,RiverFlowSample flow) {
        if(!SalmonReading.moving(flow,bed.getY()+1)||bed.getY()+depth>flow.maxY()) return null;
        return compass(-flow.dirX(),-flow.dirZ());
    }

    static Component read(Notes notes,BlockPos bed,IntPredicate water,Supplier<RiverFlowSample> current) {
        if(!active(notes)) return null;
        // Match the survey's horizontal spacing. The bearing starts at the clicked bar, not at the player.
        var anchor=notes.second()==null?notes.first():notes.anchor();
        if(!anchor.within(bed.getX(),bed.getZ(),FieldSurvey.PAN_SPAN)) return text("far");
        int depth=PanAction.waterAbove(water);
        if(depth<PanAction.MIN_WATER||depth>PanAction.MAX_WATER) return text("depth");
        var upstream=upstreamAt(bed,depth,current.get());
        if(upstream==null) return text("quiet");
        int dx=anchor.x()-bed.getX(),dz=anchor.z()-bed.getZ();
        if(dx*dx+dz*dz<FieldSurvey.PAN_SPACING*FieldSurvey.PAN_SPACING) {
            if(notes.second()==null) return text("move",upstream);
            return text("bank",upstream,text("bank."+anchor.clue().ore.id()));
        }
        var back=compass(dx,dz);
        // Never label an equal or ungraded pair as coarser. Do not infer connectivity from a shared scale key.
        if(notes.sorting()!=0) return text("coarser",upstream,back);
        return text(notes.second()==null?"compare":"latest",upstream,back);
    }
}
