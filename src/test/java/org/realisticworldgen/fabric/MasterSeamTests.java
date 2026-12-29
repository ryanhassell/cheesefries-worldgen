package org.realisticworldgen.fabric;

import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.NbtOps;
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
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.Deposits.Ore.DIAMOND;

class MasterSeamTests {
    private static final BlockPos EDGE=new BlockPos(64,91,-832),NORMAL=new BlockPos(61,92,-840);
    private static Deposit pipe;

    @BeforeAll static void setup() {
        ProspectorTests.setup();
        var model=new PlanetModel(847,new PlanetConfig(4096,32,8,.55,1,.45,63,PlanetConfig.Topology.WRAPPED,true));
        pipe=Deposits.of(model).guaranteed(DIAMOND);
        for(var p:List.of(EDGE,NORMAL))
            assertTrue(MineralSurvey.matches(pipe,p.getX(),p.getY(),p.getZ(),DIAMOND));
    }

    // Two actual columns of the guaranteed pipe. Control which blocks and chunks remain available.
    static class Bed implements MineralSurvey.Ground,MineralSurvey.Loaded {
        boolean normal,placed,denied,mined,blocked,unloaded;
        int reads,lookups,ids;
        MapItemSavedData saved;
        public MineralSurvey.Ground chunk(int x,int z) {
            lookups++;
            return !unloaded&&(x==4&&z==-52||normal&&x==3&&z==-53)?this:null;
        }
        public boolean inside(int x,int z) {return !denied;}
        public boolean placed(int x,int y,int z) {return placed;}
        public int height(int x,int z) {return x==61&&z==-840?142:149;}
        public BlockState state(int x,int y,int z) {
            reads++;
            if(y>height(x,z))return Blocks.AIR.defaultBlockState();
            if(blocked&&y==141)return Blocks.LAVA.defaultBlockState();
            var pos=new BlockPos(x,y,z);
            if(!mined&&(EDGE.equals(pos)||normal&&NORMAL.equals(pos)))return Blocks.DIAMOND_ORE.defaultBlockState();
            return Blocks.STONE.defaultBlockState();
        }
        public Deposits.Ore ore(BlockState s) {return s.is(Blocks.DIAMOND_ORE)?DIAMOND:null;}
        MineralSurvey.Find find(int offset) {
            reads=lookups=0;
            var origin=EDGE.offset(offset,58,24);
            var hit=MineralSurvey.survey(origin,MineralSurvey.District.GEMS,r->List.of(pipe),this);
            int passes=offset<=MineralSurvey.RADIUS&&hit!=null?1:2;
            assertTrue(reads<=passes*MineralSurvey.MAX_READS&&lookups<=passes*MineralSurvey.MAX_CHUNKS);
            return hit;
        }
        MerchantOffer listing(int level) {
            assertEquals(5,level);
            var hit=find(24);
            var map=new ItemStack(Items.FILLED_MAP);
            var result=ProspectingMap.issue(map,hit,this,pos->{
                map.set(DataComponents.MAP_ID,new MapId(++ids));
                return saved=ProspectingMap.sheet(pos.getX(),pos.getZ());
            });
            assertFalse(result.isEmpty(),"Only remaining ore lies on a paper seam");
            return new MerchantOffer(new ItemCost(Items.EMERALD,26),Optional.of(new ItemCost(Items.COMPASS)),result,3,25,.05f);
        }
    }

    @Test void lastDiamondCanStockAMasterAndSurviveSavedMapReadback() {
        var bed=new Bed();
        var offers=new MerchantOffers();
        ProspectorRestock.renew(offers,5,bed,n->n-1,bed::listing);
        assertEquals(1,offers.size());
        var lead=SurveyTable.lead(offers.getFirst().getResult());
        assertEquals(new SurveyTable.Lead(DIAMOND,64,-832),lead);
        assertEquals(1,bed.ids);
        assertFalse(SurveyTable.supported(lead,MapItemSavedData.createFresh(64,-832,(byte)1,true,true,Level.OVERWORLD)));
        var tag=MapItemSavedData.CODEC.encodeStart(NbtOps.INSTANCE,bed.saved).getOrThrow();
        var saved=MapItemSavedData.CODEC.parse(NbtOps.INSTANCE,tag).getOrThrow();
        assertEquals(64,saved.centerX);
        assertEquals(-832,saved.centerZ);
        assertTrue(SurveyTable.supported(lead,saved));
        assertEquals(58,SurveyTable.sample(lead,bed,()->List.of(pipe)).depth());
    }

    @Test void preferAnOrdinarySheetAndKeepBothRadiiAndSafetyChecks() {
        var bed=new Bed();
        assertEquals(new MineralSurvey.Find(DIAMOND,EDGE.above(58),58),bed.find(248));
        assertNull(bed.find(401));
        bed.normal=true;
        assertEquals(new MineralSurvey.Find(DIAMOND,NORMAL.above(50),50),bed.find(24));
        bed.normal=false;
        bed.placed=true;assertNull(bed.find(24));
        bed.placed=false;bed.mined=true;assertNull(bed.find(24));
        bed.mined=false;bed.blocked=true;assertNull(bed.find(24));
        bed.blocked=false;bed.denied=true;assertNull(bed.find(24));
        bed.denied=false;bed.unloaded=true;assertNull(bed.find(24));
        assertEquals(0,bed.reads);
    }
}
