package org.realisticworldgen.fabric;

import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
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
import static org.realisticworldgen.fabric.SurveyOrder.Result.*;
import static org.realisticworldgen.planet.Deposits.Ore.*;

class SurveyOrderTests {
    @BeforeAll static void setup() {ProspectorTests.setup();}

    @Test void everySampleRequiresItsRealTradeRankAndAnIdleOwner() {
        assertEquals(19,ProspectorGuide.ALL.size());
        for(var entry:ProspectorGuide.ALL) {
            int level=District.forOre(entry.ore).ordinal()+2;
            for(int rank=1;rank<=5;rank++) {
                assertEquals(BUSY,SurveyOrder.denied(true,rank,entry.ore));
                assertEquals(rank<level?LOCKED:null,SurveyOrder.denied(false,rank,entry.ore));
            }
        }
        assertTrue(SurveyOrder.elapsed(null,0));
        assertFalse(SurveyOrder.elapsed(900L,999));
        assertTrue(SurveyOrder.elapsed(900L,1000));
    }

    @Test void aDifferentOreDoesNotSpendTheLoadedBudgetOrSubstituteForTheSample() {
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

    @Test void sameVeinDifferentOresDoNotRotateOrReplenishASpentTrade() {
        var f=new Vein();var rack=new MerchantOffers();
        var original=blank();f.draw(original.getResult(),GOLD);
        original.setToOutOfStock();
        rack.add(original);
        assertEquals(GOLD,SurveyTable.lead(original.getResult()).ore());
        assertEquals(READY,SurveyOrder.order(rack,SILVER,()->true,SurveyOrderTests::blank,s->f.draw(s,SILVER)));
        assertSame(original,rack.getFirst());assertTrue(original.isOutOfStock());
        var silver=rack.getLast();
        assertEquals(SILVER,SurveyTable.lead(silver.getResult()).ore());
        assertSame(silver,rack.getRecipeFor(silver.getCostA(),silver.getCostB(),1));
        var purchased=silver.assemble();
        assertEquals(LISTED,SurveyOrder.order(rack,SILVER,()->fail(),()->fail(),s->fail()));
        assertEquals(SOLD,SurveyOrder.order(rack,GOLD,()->fail(),()->fail(),s->fail()));
        ProspectorRestock.renew(rack,5,f,n->0,l->null);
        assertEquals(List.of(original,silver),rack);
        f.mined=true;
        ProspectorRestock.renew(rack,5,f,n->0,l->null);
        assertEquals(List.of(original),rack);
        assertEquals(MISS,SurveyOrder.order(rack,SILVER,()->true,SurveyOrderTests::blank,s->f.draw(s,SILVER)));
        assertEquals(List.of(original),rack);assertEquals(2,f.ids);
        assertEquals(SILVER,SurveyTable.lead(purchased).ore());
    }

    @Test void coldBusyCappedOrRemovedTradesNeverSurvey() {
        var rack=new MerchantOffers();
        assertEquals(BUSY,SurveyOrder.order(rack,IRON,()->false,()->fail(),s->fail()));
        assertEquals(UNAVAILABLE,SurveyOrder.order(rack,IRON,()->true,()->null,s->fail()));
        assertEquals(MISS,SurveyOrder.order(rack,IRON,()->true,SurveyOrderTests::blank,s->{}));
        assertTrue(rack.isEmpty());
        for(int i=0;i<32;i++) rack.add(blank());
        assertEquals(FULL,SurveyOrder.order(rack,IRON,()->fail(),()->fail(),s->fail()));
        assertEquals(32,rack.size());
    }
}
