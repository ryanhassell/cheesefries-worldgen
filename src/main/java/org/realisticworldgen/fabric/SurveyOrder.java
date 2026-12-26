package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import org.realisticworldgen.planet.Deposits;
import org.realisticworldgen.planet.Deposits.Ore;

/** Show a sample at its owner's table. Only an ordinary, paid merchant offer persists. */
final class SurveyOrder {
    private SurveyOrder() {}
    static final String KEY="message."+RealisticWorldgen.ID+".survey_order.";
    // Server thread only. Limit retries across players without adding anything to a villager's save.
    private static final Map<Villager,Long> LAST=new WeakHashMap<>();

    enum Result {
        OWNER, BUSY, COLD, UNAVAILABLE, LOCKED, LISTED, SOLD, FULL, MISS, READY;

        Component line(Ore ore) {
            return Component.translatable(KEY+name().toLowerCase(java.util.Locale.ROOT),
                    ProspectingMap.mineral(ore),Component.translatable("merchant.level."+(MineralSurvey.District.forOre(ore).ordinal()+2)));
        }
    }

    static Ore sample(ItemStack stack,ItemStack offhand,InteractionHand hand) {
        if(hand!=InteractionHand.MAIN_HAND||!stack.is(Items.COMPASS)||offhand.is(Items.WRITTEN_BOOK)) return null;
        var entry=ProspectorGuide.sample(offhand);
        return entry==null?null:entry.ore;
    }

    static boolean use(ItemStack stack,Player player,InteractionHand hand,BlockPos pos) {
        if(player==null) return false;
        var off=player.getOffhandItem();
        boolean guide=MasterCharts.accepts(stack,off,hand);
        var ore=sample(stack,off,hand);
        if(!guide&&ore==null) return false;
        if(player instanceof ServerPlayer server&&!server.isSpectator()&&!server.getCooldowns().isOnCooldown(stack)) {
            server.sendOverlayMessage(guide?MasterCharts.consult(server,pos,off):request(server.level(),pos,ore).line(ore));
            server.getCooldowns().addCooldown(stack,10);
        }
        return true;
    }

    static Villager owner(ServerLevel world,BlockPos pos) {
        var site=GlobalPos.of(world.dimension(),pos);
        var owners=new ArrayList<Villager>(2);
        world.getEntities(EntityTypeTest.forClass(Villager.class),new AABB(pos).inflate(4),
                v->v.isAlive()&&!v.isBaby()&&v.getVillagerData().profession().is(ProspectorContent.PROFESSION)
                        &&v.getBrain().getMemory(MemoryModuleType.JOB_SITE).filter(site::equals).isPresent(),owners,2);
        return owners.size()==1?owners.getFirst():null;
    }

    private static Result request(ServerLevel world,BlockPos pos,Ore ore) {
        if(world.dimension()!=Level.OVERWORLD||!(world.getChunkSource().getGenerator() instanceof PlanetChunkGenerator gen))
            return Result.UNAVAILABLE;
        var trader=owner(world,pos);
        if(trader==null) return Result.OWNER;
        var district=MineralSurvey.District.forOre(ore);
        int level=district.ordinal()+2;
        var denied=denied(trader.getTradingPlayer()!=null,trader.getVillagerData().level(),ore);
        if(denied!=null) return denied;
        // Never build the planet-wide guarantee index from a click.
        var deposits=gen.model().derived(Deposits.class);
        if(deposits==null) return Result.COLD;
        return order(trader.getOffers(),ore,()->{
            long now=world.getGameTime();
            if(!elapsed(LAST.get(trader),now)) return false;
            LAST.put(trader,now);
            return true;
        },()->ProspectorRestock.listing(trader,world,level,true),
                stack->ProspectingMap.draw(stack,world,trader.blockPosition(),deposits,district,ore));
    }

    static Result denied(boolean trading,int rank,Ore ore) {
        if(trading) return Result.BUSY;
        return rank<MineralSurvey.District.forOre(ore).ordinal()+2?Result.LOCKED:null;
    }

    static boolean elapsed(Long last,long now) {
        return last==null||now<last||now-last>=100;
    }

    // Keep every old offer, including used ones. One per mineral bounds even a fully explored village.
    static Result order(MerchantOffers offers,Ore ore,BooleanSupplier reserve,Supplier<MerchantOffer> quote,
                        Consumer<ItemStack> draw) {
        if(offers.size()>=32) return Result.FULL;
        for(var offer:offers) {
            var lead=SurveyTable.lead(offer.getResult());
            if(lead!=null&&lead.ore()==ore) return offer.isOutOfStock()?Result.SOLD:Result.LISTED;
        }
        if(!reserve.getAsBoolean()) return Result.BUSY;
        var offer=quote.get();
        if(offer==null) return Result.UNAVAILABLE;
        draw.accept(offer.getResult());
        var lead=SurveyTable.lead(offer.getResult());
        if(lead==null||lead.ore()!=ore) return Result.MISS;
        offers.add(offer);
        return Result.READY;
    }
}
