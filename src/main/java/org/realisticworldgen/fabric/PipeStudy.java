package org.realisticworldgen.fabric;

import java.util.List;
import java.util.function.Function;
import net.minecraft.advancements.AdvancementProgress;
import net.minecraft.advancements.triggers.CriteriaTriggers;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits;
import org.realisticworldgen.planet.Deposits.Part;
import org.realisticworldgen.planet.Geology;
import org.realisticworldgen.planet.RockFamily;

/** Compare the exposed rock to a garnet in hand. No provenance, pipe grade or hidden layer is queried. */
final class PipeStudy {
    private PipeStudy() {}
    static final String KEY="message."+RealisticWorldgen.ID+".pipe_study.";
    static final Identifier PAGE=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"prospecting/pipe_study");
    enum Layer {
        CAP("cap"),INTERIOR("interior"),DIAMOND("diamond");
        final String id;
        Layer(String id) {this.id=id;}
    }
    static final List<Layer> LAYERS=List.of(Layer.values());

    static boolean reference(ItemStack other) {
        return !other.isEmpty()&&!other.is(Items.FILLED_MAP)&&other.is(NewOreItems.GARNET);
    }
    static boolean candidate(BlockState state) {
        return state.is(Blocks.TUFF)||state.is(RockContent.rock(RockFamily.BRECCIA))
                ||state.is(OphioliteContent.SERPENTINITE)||state.is(OphioliteContent.PERIDOTITE)
                ||state.getBlock()==HostOreContent.of(Deposits.Ore.DIAMOND,OphioliteContent.SERPENTINITE);
    }

    static Layer layer(Part part) {
        return switch(part) {
            case CAP -> Layer.CAP;
            case GANGUE,HALO -> Layer.INTERIOR;
            case ORE -> Layer.DIAMOND;
            default -> null;
        };
    }

    static Layer identify(Deposit body,Geology.Province province,BlockPos pos,BlockState visible) {
        if(body.type!=Deposits.Type.KIMBERLITE_PIPE||(!body.promoted&&!body.type.hosts.contains(province))) return null;
        int x=pos.getX(),y=pos.getY(),z=pos.getZ();
        var part=body.part(x,y,z);
        var layer=layer(part);
        if(layer==null) return null;
        // All four pipe parts have a fixed rock. The cap even has a position-specific tuff pattern.
        var expected=DepositBlocks.block(body,part,Blocks.STONE.defaultBlockState(),x,y,z);
        return visible.is(expected.getBlock())?layer:null;
    }

    static Component line(String key) {return Component.translatable(KEY+key);}
    static Component evidence(Layer observed,AdvancementProgress progress) {
        int count=0;
        Layer missing=null;
        for(var layer:LAYERS) {
            var c=progress.getCriterion(layer.id);
            if(c!=null&&c.isDone()) count++;
            else if(missing==null) missing=layer;
        }
        var next=line(missing==null?"complete":"seek."+missing.id);
        return Component.translatable(KEY+"record",count,line("seen."+observed.id),next);
    }

    private static Component record(ServerPlayer player,Layer layer) {
        var entry=player.level().getServer().getAdvancements().get(PAGE);
        if(entry==null) return line("seen."+layer.id);
        for(var required:LAYERS) {
            var criterion=entry.value().criteria().get(required.id);
            if(criterion==null||criterion.trigger()!=CriteriaTriggers.IMPOSSIBLE) return line("seen."+layer.id);
        }
        var book=player.getAdvancements();
        var progress=book.getOrStartProgress(entry);
        var current=progress.getCriterion(layer.id);
        if(current!=null&&!current.isDone()) book.award(entry,layer.id);
        return evidence(layer,progress);
    }

    static Component study(Iterable<Deposit> bodies,Geology.Province province,BlockPos pos,BlockState state,
                           Function<Layer,Component> learn) {
        for(var body:bodies) {
            var layer=identify(body,province,pos,state);
            if(layer!=null) return learn.apply(layer);
        }
        return line("uncertain");
    }

    // HandLensItem has already checked the first ray hit and cooldown. Never build a planet cache here.
    static Component inspect(ServerPlayer player,BlockPos pos,BlockState state,Component ordinary) {
        if(!candidate(state)) return ordinary;
        var level=player.level();
        if(level.dimension()!=Level.OVERWORLD||!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator gen))
            return ordinary;
        var model=gen.model();
        var deposits=model.derived(Deposits.class);
        if(deposits==null) return line("unready");
        int x=pos.getX(),z=pos.getZ();
        var province=model.geology.at(x+.5,z+.5);
        return study(deposits.near(x,z,x,z),province,pos,state,layer->record(player,layer));
    }
}
