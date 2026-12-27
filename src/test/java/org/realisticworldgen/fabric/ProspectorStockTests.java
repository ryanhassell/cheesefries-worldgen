package org.realisticworldgen.fabric;

import com.mojang.serialization.JsonOps;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.MineralSurvey.*;
import static org.realisticworldgen.fabric.ProspectorTests.ORIGIN;
import static org.realisticworldgen.planet.Deposits.Ore.*;

class ProspectorStockTests {
    @BeforeAll static void setup() {ProspectorTests.setup();}

    @Test void targetedSurveyRejectsOtherOresBeforeReadingChunks() {
        var f=new MasterSurveyTests.Field();
        var calls=List.of(RADIUS,EXTENDED);
        assertNull(survey(ORIGIN,District.WORKINGS,IRON,f::bodies,f));
        assertEquals(calls,f.radii);assertEquals(0,f.chunks);
        f.radii.clear();
        var hit=survey(ORIGIN,District.WORKINGS,COAL,f::bodies,f);
        assertEquals(COAL,hit.ore());assertEquals(calls,f.radii);
        assertTrue(f.chunks<=2*MAX_CHUNKS&&f.reads<=2*MAX_READS);
        f.unloaded=true;
        assertNull(survey(ORIGIN,District.WORKINGS,COAL,f::bodies,f));
        f.unloaded=false;f.mined=true;
        assertNull(survey(ORIGIN,District.WORKINGS,COAL,f::bodies,f));
    }

    static final class Vein implements Ground,Loaded {
        final Deposit body=new Deposit(Deposits.Type.EPITHERMAL_GOLD,73,8,8,80,29,55,1.7,.34,1,15,.21,.16,true,true,null);
        boolean mined;
        int reads,lookups,ids;
        public Ground chunk(int x,int z) {lookups++;return x==0&&z==0?this:null;}
        public boolean inside(int x,int z) {return true;}
        public int height(int x,int z) {return 96;}
        public BlockState state(int x,int y,int z) {
            reads++;
            if(y>96) return Blocks.AIR.defaultBlockState();
            return switch(body.part(x,y,z)) {
                case ORE -> Blocks.GOLD_ORE.defaultBlockState();
                case SECOND -> (mined?Blocks.STONE:Blocks.IRON_ORE).defaultBlockState();
                default -> Blocks.STONE.defaultBlockState();
            };
        }
        public Deposits.Ore ore(BlockState s) {
            return s.is(Blocks.GOLD_ORE)?GOLD:s.is(Blocks.IRON_ORE)?SILVER:null;
        }
        void draw(ItemStack stack,Deposits.Ore ore) {
            reads=lookups=0;
            var f=survey(ORIGIN,District.PRECIOUS,ore,r->List.of(body),this);
            assertTrue(reads<=2*MAX_READS&&lookups<=2*MAX_CHUNKS);
            ProspectingMap.issue(stack,f,this,p->{
                stack.set(DataComponents.MAP_ID,new MapId(++ids));
                return MapItemSavedData.createFresh(p.getX(),p.getZ(),(byte)1,true,true,Level.OVERWORLD);
            });
        }
    }

    static MerchantOffer blank() {
        return new MerchantOffer(new ItemCost(Items.EMERALD,20),Optional.of(new ItemCost(Items.COMPASS)),
                new ItemStack(Items.FILLED_MAP),3,20,.05f);
    }

    @Test void differentOresInOneVeinKeepTheirOwnStockAndMapIds() {
        var f=new Vein();
        var rack=new MerchantOffers();
        var original=blank();
        f.draw(original.getResult(),GOLD);
        original.setToOutOfStock();
        rack.add(original);
        var silver=blank();
        f.draw(silver.getResult(),SILVER);
        rack.add(silver);
        assertEquals(GOLD,SurveyTable.lead(original.getResult()).ore());
        assertEquals(SILVER,SurveyTable.lead(silver.getResult()).ore());
        assertSame(silver,rack.getRecipeFor(silver.getCostA(),silver.getCostB(),1));
        var purchased=silver.assemble();
        ProspectorRestock.renew(rack,5,f,n->0,l->null);
        assertEquals(List.of(original,silver),rack);
        assertTrue(original.isOutOfStock());
        f.mined=true;
        ProspectorRestock.renew(rack,5,f,n->0,l->null);
        assertEquals(List.of(original),rack);
        assertTrue(original.isOutOfStock());
        var miss=new ItemStack(Items.FILLED_MAP);
        f.draw(miss,SILVER);
        assertFalse(miss.has(DataComponents.MAP_ID));
        assertEquals(2,f.ids);
        assertEquals(SILVER,SurveyTable.lead(purchased).ore());
        assertEquals(new MapId(2),purchased.get(DataComponents.MAP_ID));
    }

    private static MerchantOffer supplies() {
        return new MerchantOffer(new ItemCost(Items.EMERALD,5),Optional.empty(),new ItemStack(Items.COMPASS),6,15,.05f);
    }

    @Test void previousMasterKeepsHisTradeRowsUsesAndDiscountThroughReloadAndPayment() {
        var stock=new MerchantOffers();
        stock.add(supplies());
        stock.add(new MasterSurveyTests.Field().listing(2));
        stock.add(ProspectorTests.offer(new ProspectorTests.Bed()));
        stock.getLast().increaseUses();
        var ops=RegistryOps.create(JsonOps.INSTANCE,RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY));
        var old=MerchantOffers.CODEC.encodeStart(ops,stock).getOrThrow();
        var rows=MerchantOffers.CODEC.parse(ops,old).getOrThrow();
        var sale=rows.getLast();
        sale.setSpecialPriceDiff(-3);
        var snapshot=MerchantOffers.CODEC.encodeStart(ops,rows).getOrThrow();
        for(int i=0;i<3;i++)
            assertEquals(DIAMOND,SurveyTable.lead(sale.assemble()).ore());
        assertEquals(snapshot,MerchantOffers.CODEC.encodeStart(ops,rows).getOrThrow());
        assertEquals(1,sale.getUses());
        assertEquals(23,sale.getCostA().getCount());
        var gems=new ItemStack(Items.EMERALD,23);
        var compass=new ItemStack(Items.COMPASS);
        assertSame(sale,rows.getRecipeFor(gems,compass,2));
        assertFalse(sale.take(gems,ItemStack.EMPTY));
        assertTrue(sale.take(gems,compass));
        sale.increaseUses();
        assertTrue(gems.isEmpty()&&compass.isEmpty());
        var bought=sale.assemble();
        assertEquals(DIAMOND,SurveyTable.lead(bought).ore());
        assertEquals(stock.getLast().getResult().get(DataComponents.MAP_ID),bought.get(DataComponents.MAP_ID));
        assertEquals(2,sale.getUses());
        assertEquals(-3,sale.getSpecialPriceDiff());
    }
}
