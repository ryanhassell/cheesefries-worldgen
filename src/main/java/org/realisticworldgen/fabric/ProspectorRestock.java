package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.function.IntFunction;
import java.util.function.IntUnaryOperator;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Unit;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.MapDecorations;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.maps.MapDecorationTypes;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import org.realisticworldgen.planet.Deposits.Ore;

/** Fill at most one missing map slot per actual work-site restock. Never modify a purchased map. */
public final class ProspectorRestock {
    private ProspectorRestock() {}
    private static final List<String> LISTINGS=List.of("workings","base_metals","precious_metals","gems");
    static final String MARKER="prospect/";

    public static void check(Villager trader) {
        if(!trader.getVillagerData().profession().is(ProspectorContent.PROFESSION)
                ||trader.getVillagerData().level()<2||trader.getTradingPlayer()!=null
                ||!(trader.level() instanceof ServerLevel world)||world.dimension()!=Level.OVERWORLD
                ||!(world.getChunkSource().getGenerator() instanceof PlanetChunkGenerator)) return;
        renew(trader.getOffers(),trader.getVillagerData().level(),MineralSurvey.loaded(world),
                trader.getRandom()::nextInt,level->listing(trader,world,level,false));
    }

    static MerchantOffer listing(Villager trader,ServerLevel world,int level,boolean quote) {
        var access=world.registryAccess();
        var trade=access.lookupOrThrow(Registries.VILLAGER_TRADE)
                .get(ProspectorContent.id("prospector/"+LISTINGS.get(level-2))).orElse(null);
        var key=trader.getVillagerData().profession().value().getTrades(level);
        var set=access.lookupOrThrow(Registries.TRADE_SET).getValue(key);
        // Respect removed listings and packs which change these levels into a random selection.
        if(trade==null||set==null||!set.trades().contains(trade)) return null;
        var params=new LootParams.Builder(world).withParameter(LootContextParams.ORIGIN,trader.position())
                .withParameter(LootContextParams.THIS_ENTITY,trader)
                .withParameter(LootContextParams.ADDITIONAL_COST_COMPONENT_ALLOWED,Unit.INSTANCE)
                .create(LootContextParamSets.VILLAGER_TRADE);
        var context=new LootContext.Builder(params).create(set.randomSequence());
        if(set.calculateNumberOfTrades(context)<set.trades().size()) return null;
        return quote?ProspectingMap.quote(trade.value(),context,level):trade.value().getOffer(context);
    }

    static void renew(MerchantOffers offers,int level,MineralSurvey.Loaded chunks,IntUnaryOperator pick,
                      IntFunction<MerchantOffer> survey) {
        var kept=EnumSet.noneOf(MineralSurvey.District.class);
        var it=offers.iterator();
        while(it.hasNext()) {
            var item=it.next().getResult();
            if(!item.is(Items.FILLED_MAP)) continue;
            for(var entry:item.getOrDefault(DataComponents.MAP_DECORATIONS,MapDecorations.EMPTY).decorations().entrySet()) {
                if(!entry.getKey().startsWith(MARKER)||!entry.getValue().type().equals(MapDecorationTypes.RED_X)) continue;
                var ore=Ore.byId(entry.getKey().substring(MARKER.length()));
                var district=MineralSurvey.District.forOre(ore);
                if(district==null) continue;
                int x=(int)entry.getValue().x(),z=(int)entry.getValue().z();
                var ground=chunks.chunk(x>>4,z>>4);
                if(ground==null||stillPresent(ground,x,z,ore)) kept.add(district);
                else it.remove();
                break;
            }
        }
        var missing=new ArrayList<Integer>();
        for(int i=2;i<=Math.min(5,level);i++)
            if(!kept.contains(MineralSurvey.District.values()[i-2])) missing.add(i);
        if(missing.isEmpty()) return;
        // Keep the usual single roll when there is stock. If the rack is empty, try
        // the other unlocked listings at their own price. Stop at the first real map.
        missing.addFirst(missing.remove(pick.applyAsInt(missing.size())));
        for(int next:missing) {
            var offer=survey.apply(next);
            if(valid(offers,offer,MineralSurvey.District.values()[next-2])) {
                offers.add(offer);
                return;
            }
            if(!kept.isEmpty()) return;
        }
    }

    private static boolean valid(MerchantOffers offers,MerchantOffer candidate,MineralSurvey.District expected) {
        if(candidate==null) return false;
        var item=candidate.getResult();
        var id=item.get(DataComponents.MAP_ID);
        if(!item.is(Items.FILLED_MAP)||id==null) return false;
        for(var other:offers) if(id.equals(other.getResult().get(DataComponents.MAP_ID))) return false;
        for(var entry:item.getOrDefault(DataComponents.MAP_DECORATIONS,MapDecorations.EMPTY).decorations().entrySet()) {
            if(!entry.getKey().startsWith(MARKER)||!entry.getValue().type().equals(MapDecorationTypes.RED_X)) continue;
            var ore=Ore.byId(entry.getKey().substring(MARKER.length()));
            return MineralSurvey.District.forOre(ore)==expected;
        }
        return false;
    }

    private static boolean stillPresent(MineralSurvey.Ground ground,int x,int z,Ore ore) {
        if(!ground.inside(x,z)) return false;
        int top=ground.height(x,z);
        for(int y=top;y>=top-MineralSurvey.DEPTH;y--) {
            var state=ground.state(x,y,z);
            if(!state.getFluidState().isEmpty()||state.is(net.minecraft.world.level.block.Blocks.BEDROCK)) return false;
            if(ground.naturalOre(x,y,z,state)==ore) return true;
        }
        return false;
    }

    /** A day change or long gap can refill used trades during shouldRestock itself.
     *  Let vanilla finish all demand adjustments before adding a listing. If the uses
     *  remain, the regular restock hook owns this work visit instead. */
    public static void catchUp(Villager trader,Runnable vanilla) {
        var data=trader.getVillagerData();
        if(data.level()<2||!data.profession().is(ProspectorContent.PROFESSION)||trader.getTradingPlayer()!=null) {
            vanilla.run();
            return;
        }
        if(refilled(trader.getOffers(),vanilla)) check(trader);
    }

    static boolean refilled(MerchantOffers offers,Runnable vanilla) {
        boolean used=offers.stream().anyMatch(MerchantOffer::needsRestock);
        vanilla.run();
        return used&&offers.stream().noneMatch(MerchantOffer::needsRestock);
    }
}
