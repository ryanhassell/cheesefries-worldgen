package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import java.util.List;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.component.MapDecorations;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.VillagerTrade;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.saveddata.maps.MapDecorationTypes;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.ValidationContext;
import net.minecraft.world.level.storage.loot.functions.LootItemFunction;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import org.realisticworldgen.planet.Deposits;

/** A merchant's survey is a snapshot. Restock and multiplayer purchases share the vanilla saved map ID. */
record ProspectingMap(int level) implements LootItemFunction {
    static final MapCodec<ProspectingMap> CODEC=Codec.intRange(2,5).fieldOf("level")
            .xmap(ProspectingMap::new,ProspectingMap::level);
    private static final String KEY="map."+RealisticWorldgen.ID+".prospector.";
    static Component mineral(Deposits.Ore ore) {return Component.translatable(KEY+ore.id());}
    @Override public MapCodec<ProspectingMap> codec() {return CODEC;}
    @Override public void validate(ValidationContext context) {}

    // VillagerTrade owns the prices, predicates, uses and XP. During this one synchronous
    // roll defer its map modifier until the full offer has passed validation. No blank
    // offer leaves the request path and an absent/replaced trade cannot mint a saved ID.
    private static final ScopedValue<Quote> QUOTE=ScopedValue.newInstance();
    private static final class Quote {
        final LootContext context;
        final int level;
        int calls;
        Quote(LootContext context,int level) {this.context=context;this.level=level;}
    }

    static MerchantOffer quote(VillagerTrade trade,LootContext context,int level) {
        var state=new Quote(context,level);
        var offer=ScopedValue.where(QUOTE,state).call(()->trade.getOffer(context));
        if(offer==null||state.calls!=1||!offer.getCostA().is(Items.EMERALD)
                ||!offer.getCostB().is(Items.COMPASS)||!offer.getResult().is(Items.FILLED_MAP)
                ||offer.getResult().getCount()!=1||offer.getResult().has(DataComponents.MAP_ID)
                ||!offer.getResult().getOrDefault(DataComponents.MAP_DECORATIONS,MapDecorations.EMPTY).decorations().isEmpty()) return null;
        return offer;
    }

    @Override public ItemStack apply(ItemStack stack,LootContext context) {
        if(QUOTE.isBound()) {
            var q=QUOTE.get();
            return q.context==context&&q.level==level&&++q.calls==1?stack:ItemStack.EMPTY;
        }
        var world=context.getLevel();
        var point=context.getOptional(LootContextParams.ORIGIN);
        if(point==null||world==null||world.dimension()!=Level.OVERWORLD||!stack.is(Items.FILLED_MAP)
                ||!(world.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) return ItemStack.EMPTY;
        return draw(stack,world,BlockPos.containing(point),Deposits.of(generator.model()),
                MineralSurvey.District.values()[level-2],null);
    }

    static ItemStack draw(ItemStack stack,ServerLevel world,BlockPos origin,Deposits deposits,
                          MineralSurvey.District district,Deposits.Ore requested) {
        int x=origin.getX(),z=origin.getZ();
        var chunks=MineralSurvey.loaded(world);
        var find=MineralSurvey.survey(origin,district,requested,
                r->deposits.near(x-r,z-r,x+r,z+r),chunks);
        return issue(stack,find,chunks,pos->{
            MapItem.applyNewSavedData(world,stack,pos.getX(),pos.getZ(),(byte)1,true,true);
            return MapItem.getSavedData(stack,world);
        });
    }

    // Vanilla skips an empty result. A failed district never allocates a saved map.
    static ItemStack issue(ItemStack stack,MineralSurvey.Find find,MineralSurvey.Loaded chunks,
                           Function<BlockPos,MapItemSavedData> create) {
        if(find==null||stack.has(DataComponents.MAP_ID)) return ItemStack.EMPTY;
        var data=create.apply(find.surface());
        if(data==null) return ItemStack.EMPTY;
        chart(stack,data,find,chunks);
        return stack;
    }

    static void chart(ItemStack stack,MapItemSavedData data,MineralSurvey.Find find,MineralSurvey.Loaded chunks) {
        var pos=find.surface();
        MapItemSavedData.addTargetDecoration(stack,pos,ProspectorRestock.MARKER+find.ore().id(),MapDecorationTypes.RED_X);
        stack.set(DataComponents.CUSTOM_NAME,Component.translatable(KEY+"title",mineral(find.ore())));
        stack.set(DataComponents.LORE,new ItemLore(List.of(
                Component.translatable(KEY+(find.depth()<=12?"shallow":"deep")),
                Component.translatable(KEY+"survey"))));
        // Scale 1. One actual surface reading per 4x4 pixels, at most 256 non-loading chunk lookups.
        // Unknown territory stays blank. Exploring fills in the sketch with normal map detail.
        for(int v=0;v<128;v+=8) for(int u=0;u<128;u+=8) {
            int x=data.centerX-128+u*2,z=data.centerZ-128+v*2;
            var ground=chunks.chunk(x>>4,z>>4);
            if(ground==null) continue;
            for(int j=0;j<8;j+=4) for(int i=0;i<8;i+=4) {
                int sx=x+2*i+4,sz=z+2*j+4;
                if(!ground.inside(sx,sz)) continue;
                int h=ground.height(sx,sz);
                var state=ground.state(sx,h,sz);
                if(state.isAir()) continue;
                int relief=h-pos.getY();
                var colour=state.getFluidState().is(Fluids.WATER)?MapColor.WATER:
                        relief>8?MapColor.STONE:relief< -8?MapColor.GRASS:MapColor.SAND;
                var shade=relief>3?MapColor.Brightness.HIGH:relief< -3?MapColor.Brightness.LOW:MapColor.Brightness.NORMAL;
                byte ink=colour.getPackedId(shade);
                for(int a=0;a<4;a++) for(int b=0;b<4;b++) data.setColor(u+i+a,v+j+b,ink);
            }
        }
    }
}
