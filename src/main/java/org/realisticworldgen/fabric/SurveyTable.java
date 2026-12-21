package org.realisticworldgen.fabric;

import java.util.List;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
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

/** Check just the X already bought. Neither the shared chart nor the merchant's other copies change. */
final class SurveyTable {
    private SurveyTable() {}
    static final int RANGE=64;
    static final int COOLDOWN=20;
    private static final String KEY="message."+RealisticWorldgen.ID+".prospecting_table.";
    record Lead(Ore ore,int x,int z) {}
    record Sample(Block rock,int depth) {}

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
                    ||!MineralSurvey.onPaper(x)||!MineralSurvey.onPaper(z)) return null;
            found=new Lead(ore,x,z);
        }
        return found;
    }

    static Component check(ServerLevel level,BlockPos table,ItemStack stack,Lead lead) {
        if(level.dimension()!=Level.OVERWORLD||!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))
            return Component.translatable(KEY+"unsupported");
        return read(table,lead,MapItem.getSavedData(stack,level),MineralSurvey.loaded(level),
                ()->Deposits.of(generator.model()).near(lead.x,lead.z,lead.x,lead.z));
    }

    static Component read(BlockPos table,Lead lead,MapItemSavedData map,MineralSurvey.Loaded chunks,Supplier<List<Deposit>> geology) {
        if(map==null||map.dimension!=Level.OVERWORLD||map.scale!=1
                ||Math.abs((long)lead.x-map.centerX)>120||Math.abs((long)lead.z-map.centerZ)>120)
            return Component.translatable(KEY+"unsupported");
        double dx=(double)lead.x-table.getX(),dz=(double)lead.z-table.getZ();
        if(dx*dx+dz*dz>RANGE*RANGE)
            return Component.translatable(KEY+"nearby",RANGE);
        var ground=chunks.chunk(lead.x>>4,lead.z>>4);
        if(ground==null) return Component.translatable(KEY+"unloaded");
        var match=sample(lead,ground,geology);
        if(match==null) return Component.translatable(KEY+"unconfirmed");
        var key=OreTooltips.keyForBlock(match.rock);
        if(key==null) return Component.translatable(KEY+"unconfirmed");
        var label=Component.translatable(key);
        if(match.depth==0) return Component.translatable(KEY+"exposed",label);
        int first=4*((match.depth-1)/4)+1;
        return Component.translatable(KEY+"depth",label,first,first+3);
    }

    /** A live block alone might be placed by a player. Require the same ore in the generated body's part too.
     *  Load the local body list at most once, only after seeing a live candidate in a safe column. */
    static Sample sample(Lead lead,MineralSurvey.Ground ground,Supplier<List<Deposit>> geology) {
        int x=lead.x,z=lead.z;
        if(!ground.inside(x,z)) return null;
        int top=ground.height(x,z);
        var cover=ground.state(x,top,z);
        if(!MineralSurvey.safeSurface(ground,x,top,z,cover)) return null;
        List<Deposit> bodies=null;
        for(int depth=0;depth<=MineralSurvey.DEPTH;depth++) {
            int y=top-depth;
            var state=depth==0?cover:ground.state(x,y,z);
            if(!MineralSurvey.surveyable(state)) return null;
            if(ground.ore(state)!=lead.ore) continue;
            if(bodies==null) bodies=geology.get();
            for(var body:bodies) if(MineralSurvey.matches(body,x,y,z,lead.ore))
                return new Sample(state.getBlock(),depth);
        }
        return null;
    }
}
