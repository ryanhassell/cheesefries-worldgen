package org.realisticworldgen.fabric;

import java.util.List;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;

/** A recommendation from the master's existing listings. Never survey or generate offers here. */
public final class MasterCharts {
    private MasterCharts() {}

    public interface Stock {
        /** Null before vanilla first rolls stock. An empty saved list is already initialized. */
        List<MerchantOffer> realisticWorldgen$listedOffers();
    }

    static boolean accepts(ItemStack main,ItemStack off,InteractionHand hand) {
        return hand==InteractionHand.MAIN_HAND&&main.is(Items.COMPASS)&&ProspectorGuide.marked(off);
    }

    static Component consult(ServerPlayer player,BlockPos pos,ItemStack book) {
        var world=player.level();
        if(world.dimension()!=Level.OVERWORLD||!(world.getChunkSource().getGenerator() instanceof PlanetChunkGenerator))
            return text("unavailable");
        var guide=ProspectorGuide.read(book);
        if(guide==null) return text("edition");
        var trader=SurveyOrder.owner(world,pos);
        if(trader==null) return text("owner");
        if(trader.isTrading()||trader.isSleeping()) return text("busy");
        if(trader.getVillagerData().level()!=5) return text("master");
        if(!(trader instanceof Stock stock)) return text("unavailable");
        return suggest(stock.realisticWorldgen$listedOffers(),guide,MineralDiscoveries.history(player),
                map->MapItem.getSavedData(map,world));
    }

    private static Component text(String key,Object... args) {
        return Component.translatable(SurveyOrder.KEY+key,args);
    }

    // Keep vanilla row order, including supplies. Prefer an unrecorded guide page,
    // then a different site for a familiar mineral. Neither is a claim about live reserves.
    static Component suggest(List<MerchantOffer> offers,ProspectorGuide.Collection guide,ProspectingLog history,
                             Function<ItemStack,MapItemSavedData> saved) {
        if(offers==null) return text("speak");
        if(offers.isEmpty()) return text("empty");
        if(offers.size()>32) return text("unavailable");
        Component familiar=null;
        boolean known=false,sold=false,unreadable=false;
        for(int i=0;i<offers.size();i++) {
            var offer=offers.get(i);
            var map=offer.getResult();
            var lead=SurveyTable.lead(map);
            if(lead==null||map.getCount()!=1||!offer.getBaseCostA().is(Items.EMERALD)
                    ||!offer.getCostB().is(Items.COMPASS)) continue;
            if(offer.isOutOfStock()) {sold=true;continue;}
            if(!SurveyTable.supported(lead,saved.apply(map))) {unreadable=true;continue;}
            var site=new ProspectingLog.Site(lead.ore().id(),Level.OVERWORLD.identifier().toString(),lead.x(),lead.z());
            if(history.sites().stream().anyMatch(found->found.covers(site))) {known=true;continue;}
            var name=ProspectingMap.mineral(lead.ore());
            if(guide.samples().stream().noneMatch(page->page.ore==lead.ore())) return text("page",i+1,name);
            if(familiar==null) familiar=text("another",i+1,name);
        }
        if(familiar!=null) return familiar;
        if(known) return text("familiar");
        if(unreadable) return text("unreadable");
        if(sold) return text("wait");
        return Component.translatable("message."+RealisticWorldgen.ID+".prospecting_table.restock");
    }
}
