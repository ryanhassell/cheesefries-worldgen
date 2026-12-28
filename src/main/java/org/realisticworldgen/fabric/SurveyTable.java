package org.realisticworldgen.fabric;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.item.component.MapDecorations;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.saveddata.maps.MapDecorationTypes;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits;
import org.realisticworldgen.planet.Deposits.Ore;
import org.realisticworldgen.planet.PlanetModel;

/** Check just the X already bought. Neither the shared chart nor the merchant's other copies change. */
final class SurveyTable {
    private SurveyTable() {}
    static final int RANGE=64;
    private static final String KEY="message."+RealisticWorldgen.ID+".prospecting_table.";
    // Off-grid survey maps are valid. Validate the offset against the actual saved centre in supported().
    static boolean validCoordinate(int c) {return c>-30_000_000&&c<30_000_000;}
    record Lead(Ore ore,int x,int z) {}
    record Sample(Block rock,int depth,int top) {
        int first() {return depth==0?0:4*((depth-1)/4)+1;}
    }

    /** Old, copied and renamed charts have the same prospect/ marker. Never take a location from the title or lore. */
    static Lead lead(ItemStack stack) {
        if(!stack.is(Items.FILLED_MAP)) return null;
        var id=stack.get(DataComponents.MAP_ID);
        if(id==null||id.id()<0) return null;
        var markers=stack.getOrDefault(DataComponents.MAP_DECORATIONS,MapDecorations.EMPTY).decorations();
        Lead found=null;
        for(var entry:markers.entrySet()) {
            var marker=entry.getValue();
            if(!entry.getKey().startsWith(ProspectorRestock.MARKER)) {
                if(marker.type().equals(MapDecorationTypes.RED_X)) return null;
                continue;
            }
            if(found!=null||!marker.type().equals(MapDecorationTypes.RED_X)) return null;
            var ore=Ore.byId(entry.getKey().substring(ProspectorRestock.MARKER.length()));
            int x=(int)marker.x(),z=(int)marker.z();
            if(MineralSurvey.District.forOre(ore)==null||marker.x()!=x||marker.z()!=z
                    ||!validCoordinate(x)||!validCoordinate(z)) return null;
            found=new Lead(ore,x,z);
        }
        return found;
    }

    static Component check(ServerPlayer player,BlockPos table,ItemStack stack,Lead lead,boolean note) {
        var level=player.level();
        if(level.dimension()!=Level.OVERWORLD||!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))
            return Component.translatable(KEY+"unsupported");
        return read(table,lead,MapItem.getSavedData(stack,level),MineralSurvey.loaded(level),
                readyGeology(generator.model(),lead),note?stack:ItemStack.EMPTY,
                sample->MineralDiscoveries.surveyed(player,lead,sample));
    }

    // A cold planet is not a negative survey. Never start or wait for the global index on a click.
    static Supplier<List<Deposit>> readyGeology(PlanetModel model,Lead lead) {
        var deposits=model.derived(Deposits.class);
        return deposits==null?null:()->deposits.near(lead.x,lead.z,lead.x,lead.z);
    }

    static Component read(BlockPos table,Lead lead,MapItemSavedData map,MineralSurvey.Loaded chunks,Supplier<List<Deposit>> geology) {
        return read(table,lead,map,chunks,geology,ItemStack.EMPTY);
    }

    static boolean supported(Lead lead,MapItemSavedData map) {
        return map!=null&&map.dimension==Level.OVERWORLD&&map.scale==1
                &&Math.abs((long)lead.x-map.centerX)<=120&&Math.abs((long)lead.z-map.centerZ)<=120;
    }

    static boolean near(BlockPos pos,Lead lead) {
        double dx=(double)lead.x-pos.getX(),dz=(double)lead.z-pos.getZ();
        return dx*dx+dz*dz<=RANGE*RANGE;
    }

    static Component read(BlockPos table,Lead lead,MapItemSavedData map,MineralSurvey.Loaded chunks,
                          Supplier<List<Deposit>> geology,ItemStack notebook) {
        return read(table,lead,map,chunks,geology,notebook,sample->{});
    }

    static Component read(BlockPos table,Lead lead,MapItemSavedData map,MineralSurvey.Loaded chunks,
                          Supplier<List<Deposit>> geology,ItemStack notebook,Consumer<Sample> confirmed) {
        if(!supported(lead,map)) return Component.translatable(KEY+"unsupported");
        if(!near(table,lead))
            return Component.translatable(KEY+"nearby",RANGE);
        boolean writing=!notebook.isEmpty();
        if(writing&&notebook.getCount()!=1) return SurveyNotes.text("single");
        var ground=chunks.chunk(lead.x>>4,lead.z>>4);
        if(ground==null) return Component.translatable(KEY+"unloaded");
        if(geology==null) return Component.translatable("menu."+RealisticWorldgen.ID+".prospector.order.cold");
        var match=sample(lead,ground,geology);
        if(match==null) {
            if(writing) SurveyNotes.unconfirmed(notebook,lead);
            return Component.translatable(KEY+"unconfirmed");
        }
        var key=OreTooltips.keyForBlock(match.rock);
        if(key==null) return Component.translatable(KEY+"unconfirmed");
        confirmed.accept(match);
        var label=Component.translatable(key);
        if(writing) return SurveyNotes.save(notebook,lead,match,label);
        int first=match.first();
        return first==0?Component.translatable(KEY+"exposed",label)
                :Component.translatable(KEY+"depth",label,first,first+3);
    }

    /** A live block alone might be placed by a player. Require the same ore in the generated body's part too.
     *  Load the local body list at most once, only after seeing a live candidate in a safe column. */
    static Sample sample(Lead lead,MineralSurvey.Ground ground,Supplier<List<Deposit>> geology) {
        int x=lead.x,z=lead.z;
        if(!ground.inside(x,z)) return null;
        int top=ground.height(x,z);
        var cover=ground.state(x,top,z);
        int first=MineralSurvey.thinCover(cover)?1:0;
        if(first!=0) cover=ground.state(x,top-first,z);
        if(!MineralSurvey.safeSurface(ground,x,top,z,cover)) return null;
        List<Deposit> bodies=null;
        for(int depth=first;depth<=MineralSurvey.DEPTH;depth++) {
            int y=top-depth;
            var state=depth==first?cover:ground.state(x,y,z);
            if(!MineralSurvey.surveyable(state)) return null;
            if(ground.naturalOre(x,y,z,state)!=lead.ore) continue;
            if(bodies==null) bodies=geology.get();
            for(var body:bodies) if(MineralSurvey.matches(body,x,y,z,lead.ore))
                return new Sample(state.getBlock(),depth,top);
        }
        return null;
    }
}
