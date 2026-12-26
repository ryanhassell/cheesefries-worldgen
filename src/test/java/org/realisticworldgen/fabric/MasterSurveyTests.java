package org.realisticworldgen.fabric;

import java.util.ArrayList;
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
import net.minecraft.world.level.saveddata.maps.MapDecorationTypes;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits.Ore;
import org.realisticworldgen.planet.Deposits.Part;
import org.realisticworldgen.planet.Deposits.Type;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.MineralSurvey.*;
import static org.realisticworldgen.fabric.ProspectorTests.ORIGIN;

class MasterSurveyTests {
    @BeforeAll static void setup() {ProspectorTests.setup();}

    static Deposit seam(int z) {
        return new Deposit(Type.COAL_SEAM,10,8,z,88,80,56,3.5,.25,.04,-.04,0,0,true,false,null);
    }

    static class Field implements Loaded,Ground {
        Deposit coal=seam(248);
        boolean busy,unloaded,mined,denied,lava,wrong;
        int reads,chunks,ids;
        final ArrayList<Integer> radii=new ArrayList<>(),tiers=new ArrayList<>();
        List<Deposit> bodies(int radius) {
            radii.add(radius);
            var list=new ArrayList<Deposit>();
            if(busy) {list.add(seam(8));list.add(seam(-248));}
            if(coal.touches(-radius,-radius,radius,radius)) list.add(coal);
            return list;
        }
        public Ground chunk(int x,int z) {
            chunks++;
            return !unloaded&&(busy||x==0&&z==((int)coal.z>>4))?this:null;
        }
        public int height(int x,int z) {return 112;}
        public boolean inside(int x,int z) {return !denied;}
        public BlockState state(int x,int y,int z) {
            reads++;
            if(y>112) return Blocks.AIR.defaultBlockState();
            if(lava&&y==111) return Blocks.LAVA.defaultBlockState();
            if(!mined&&coal.part(x,y,z)==Part.ORE)
                return (wrong?Blocks.IRON_ORE:Blocks.COAL_ORE).defaultBlockState();
            return Blocks.STONE.defaultBlockState();
        }
        public Ore ore(BlockState s) {return s.is(Blocks.COAL_ORE)?Ore.COAL:s.is(Blocks.IRON_ORE)?Ore.IRON:null;}
        Find find(District district) {
            reads=chunks=0;radii.clear();
            var result=survey(ORIGIN,district,this::bodies,this);
            assertTrue(chunks<=radii.size()*MAX_CHUNKS&&reads<=radii.size()*MAX_READS);
            return result;
        }
        MerchantOffer listing(int level) {
            tiers.add(level);
            var hit=find(District.values()[level-2]);
            var stack=new ItemStack(Items.FILLED_MAP);
            var result=ProspectingMap.issue(stack,hit,this,pos->{
                stack.set(DataComponents.MAP_ID,new MapId(++ids));
                return MapItemSavedData.createFresh(pos.getX(),pos.getZ(),(byte)1,true,true,Level.OVERWORLD);
            });
            if(result.isEmpty()) return null;
            assertEquals(2,level);
            return new MerchantOffer(new ItemCost(Items.EMERALD,10),Optional.of(new ItemCost(Items.COMPASS)),result,3,10,.05f);
        }
    }

    // One last coal block at the real body position. Replacing it only changes the placement record.
    static final class WorkedSeam extends Field {
        final BlockPos last;
        BlockPos remaining;
        boolean replaced;
        WorkedSeam() {
            var hit=new Field().find(District.WORKINGS);
            last=hit.surface().below(hit.depth());
        }
        @Override public BlockState state(int x,int y,int z) {
            var s=super.state(x,y,z);
            if(!s.is(Blocks.COAL_ORE)) return s;
            var p=new BlockPos(x,y,z);
            return last.equals(p)||p.equals(remaining)?s:Blocks.STONE.defaultBlockState();
        }
        @Override public boolean placed(int x,int y,int z) {
            return replaced&&last.equals(new BlockPos(x,y,z));
        }
    }

    @Test void replacingTheLastCoalCannotSellOrConfirmTheExhaustedSeam() {
        var b=new WorkedSeam();
        var rack=new MerchantOffers();
        ProspectorRestock.renew(rack,5,b,n->0,b::listing);
        var sale=rack.getFirst();
        var copy=sale.assemble();
        var lead=SurveyTable.lead(copy);
        var p=b.last;
        var paper=MapItemSavedData.createFresh(p.getX(),p.getZ(),(byte)1,true,true,Level.OVERWORLD);
        assertEquals(Ore.COAL,lead.ore());
        assertEquals(Part.ORE,b.coal.part(p.getX(),p.getY(),p.getZ()));
        assertNotNull(SurveyTable.sample(lead,b,()->List.of(b.coal)));
        b.replaced=true;
        assertTrue(b.state(p.getX(),p.getY(),p.getZ()).is(Blocks.COAL_ORE));
        assertNull(survey(ORIGIN,District.WORKINGS,Ore.COAL,b::bodies,b));
        var line=SurveyTable.read(p,lead,paper,b,()->fail("no natural candidate"),ItemStack.EMPTY,s->fail("pin"));
        assertTrue(line.toString().contains(".unconfirmed"));
        b.unloaded=true;
        ProspectorRestock.renew(rack,5,b,n->0,b::listing);
        assertSame(sale,rack.getFirst());
        b.unloaded=false;
        ProspectorRestock.renew(rack,5,b,n->0,b::listing);
        assertTrue(rack.isEmpty());
        assertEquals(1,b.ids);
        b.remaining=p.below();
        ProspectorRestock.renew(rack,5,b,n->0,b::listing);
        assertEquals(1,rack.size());
        assertEquals(new MapId(2),rack.getFirst().getResult().get(DataComponents.MAP_ID));
        assertTrue(ItemStack.matches(copy,sale.getResult()));
    }

    @Test void placedCoalDoesNotHideNaturalCoalBelowIt() {
        var b=new WorkedSeam();
        var sale=b.listing(2);
        var lead=SurveyTable.lead(sale.getResult());
        b.replaced=true;
        b.remaining=b.last.below();
        assertEquals(Part.ORE,b.coal.part(lead.x(),b.remaining.getY(),lead.z()));
        int depth=b.height(lead.x(),lead.z())-b.remaining.getY();
        assertEquals(depth,b.find(District.WORKINGS).depth());
        assertEquals(depth,SurveyTable.sample(lead,b,()->List.of(b.coal)).depth());
        var rack=new MerchantOffers();
        rack.add(sale);
        ProspectorRestock.renew(rack,5,b,n->0,b::listing);
        assertSame(sale,rack.getFirst());
        assertEquals(1,b.ids);
    }

    @Test void shiftSouthReproducesTheMissThenRecoversRealCoal() {
        var field=new Field();
        for(var district:District.values()) assertNull(locate(ORIGIN,district,List.of(field.coal),field));
        assertNotNull(locate(ORIGIN.offset(0,0,240),District.WORKINGS,List.of(field.coal),field));
        var hit=field.find(District.WORKINGS);
        assertEquals(List.of(160,400),field.radii);
        assertEquals(Ore.COAL,hit.ore());assertTrue(hit.surface().getZ()>=240);
        var p=hit.surface().below(hit.depth());
        assertEquals(Part.ORE,field.coal.part(p.getX(),p.getY(),p.getZ()));
        assertEquals(Ore.COAL,field.ore(field.state(p.getX(),p.getY(),p.getZ())));
    }

    @Test void cheapHitNeverRequestsTheWideList() {
        var b=new Field();b.coal=seam(8);
        assertNotNull(b.find(District.WORKINGS));
        assertEquals(List.of(RADIUS),b.radii);
    }

    @Test void spentInnerBudgetAndSterileOuterSeamCannotStarveTheNextBody() {
        var b=new Field();b.busy=true;
        var hit=b.find(District.WORKINGS);
        assertTrue(hit.surface().getZ()>RADIUS);
        assertTrue(b.reads>MAX_READS||b.chunks>MAX_CHUNKS);
    }

    @Test void outerRingCanReadAStraddlingChunkButNeverItsInnerColumns() {
        var b=new Field() {
            @Override public boolean inside(int x,int z) {
                if(radii.size()==2) assertTrue(z>RADIUS);
                return z>RADIUS;
            }
        };
        b.coal=seam(168);
        assertTrue(b.find(District.WORKINGS).surface().getZ()>RADIUS);
    }

    @Test void boundsUnloadedMinedWrongOreAndUnsafePathsNeverMint() {
        var b=new Field();
        b.coal=seam(440);assertNull(b.listing(2));
        b.coal=seam(248);
        b.unloaded=true;assertNull(b.listing(2));assertEquals(0,b.reads);
        b.unloaded=false;b.mined=true;assertNull(b.listing(2));
        b.mined=false;b.lava=true;assertNull(b.listing(2));
        b.lava=false;b.wrong=true;assertNull(b.listing(2));
        b.wrong=false;b.denied=true;assertNull(b.listing(2));
        assertEquals(0,b.ids);
    }

    @Test void emptyMasterTriesUnlockedDistrictsAndStopsOnOneWorkingsMap() {
        for(int first=0;first<4;first++) {
            var b=new Field();var offers=new MerchantOffers();
            int pick=first;
            ProspectorRestock.renew(offers,5,b,n->pick,b::listing);
            assertEquals(first+2,b.tiers.getFirst());
            assertEquals(2,b.tiers.getLast());assertTrue(b.tiers.size()<=2);
            assertEquals(1,b.ids);assertEquals(1,offers.size());
            var sale=offers.getFirst();
            assertEquals(10,sale.getCostA().getCount());assertTrue(sale.getCostB().is(Items.COMPASS));
            var result=sale.assemble();
            var marker=result.get(DataComponents.MAP_DECORATIONS).decorations().get("prospect/coal");
            assertEquals(MapDecorationTypes.RED_X,marker.type());assertTrue(marker.z()>=240);
            assertTrue(result.get(DataComponents.CUSTOM_NAME).toString().contains("prospector.coal"));
            assertTrue(ProspectingMap.issue(result,b.find(District.WORKINGS),b,p->fail("duplicate ID")).isEmpty());
            b.tiers.clear();
            ProspectorRestock.renew(offers,5,b,n->0,b::listing);
            assertEquals(List.of(3),b.tiers);assertEquals(1,b.ids);assertEquals(1,offers.size());
            b.mined=true;
            ProspectorRestock.renew(offers,5,b,n->0,b::listing);
            assertTrue(offers.isEmpty());assertEquals(1,b.ids);
            assertEquals(new MapId(1),result.get(DataComponents.MAP_ID));
        }
    }

    @Test void missesOnlyVisitUnlockedTiersOnceAndCannotDuplicateAnExistingMap() {
        for(int level=1;level<=5;level++) {
            var b=new Field();b.unloaded=true;var offers=new MerchantOffers();
            ProspectorRestock.renew(offers,level,b,n->n-1,b::listing);
            assertEquals(level-1,b.tiers.size());assertEquals(level-1,b.tiers.stream().distinct().count());
            for(int t:b.tiers) assertTrue(t>=2&&t<=level);
            assertEquals(0,b.ids);assertTrue(offers.isEmpty());
        }
        var b=new Field();var sale=b.listing(2);var offers=new MerchantOffers();offers.add(sale);
        ProspectorRestock.renew(offers,5,b,n->0,level->sale);
        assertEquals(1,offers.size());
    }
}
