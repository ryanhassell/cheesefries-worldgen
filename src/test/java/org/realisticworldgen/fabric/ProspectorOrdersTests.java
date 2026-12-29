package org.realisticworldgen.fabric;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.LodestoneTracker;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.maps.MapId;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.ProspectorOrders.*;
import static org.realisticworldgen.fabric.ProspectorTests.ORIGIN;
import static org.realisticworldgen.fabric.ProspectorTests.PIPE;

class ProspectorOrdersTests {
    /** Replay the old loaded-chunk geology fixtures against the same server checkout. */
    private record Survey(net.minecraft.core.BlockPos origin,
                          java.util.function.IntFunction<java.util.List<org.realisticworldgen.planet.Deposit>> bodies,
                          MineralSurvey.Loaded chunks,
                          java.util.function.Function<net.minecraft.world.level.saveddata.maps.MapItemSavedData,MapId> save) {
        Result buy(Inventory inventory,int i,java.util.function.BooleanSupplier claim) {
            var error=preflight(inventory,i,claim);
            if(error!=null)return new Result(ItemStack.EMPTY,error);
            var ore=ProspectorGuide.ALL.get(i).ore;
            var target=MineralSurvey.survey(origin,MineralSurvey.District.forOre(ore),ore,bodies,chunks);
            return complete(inventory,i,new Draft(target,new byte[128*128]),chunks,()->true,save);
        }
    }

    private static final UUID BUYER=new UUID(1,2);
    private static final int DIAMOND=16;

    @BeforeAll static void setup() {
        ProspectorTests.setup();
        var holder=Items.DIAMOND.builtInRegistryHolder();
        if(!holder.areComponentsBound()) holder.bindComponents(DataComponents.COMMON_ITEM_COMPONENTS);
    }

    @Test void guideOrderLabelsAndBaseCosts() {
        String[] ids="coal iron copper tin lead zinc redstone fluorite lapis silver gold platinum garnet jade opal emerald diamond ruby sapphire".split(" ");
        assertEquals(ids.length,count());
        for(int i=0;i<count();i++) {
            assertEquals(ids[i],ProspectorGuide.ALL.get(i).ore.id());
            assertEquals(Component.translatable("map.realistic_worldgen.prospector."+ids[i]),name(i));
            assertEquals(i<3?10:i<9?14:i<12?20:26,price(i));
        }
        assertTrue(icon(DIAMOND).is(Items.DIAMOND));
        icon(DIAMOND).shrink(1);
        assertEquals(1,icon(DIAMOND).getCount());
    }

    private static final class Desk {
        final EntityEquipment gear=new EntityEquipment();
        final Inventory inventory=new Inventory(null,gear);
        final ProspectorTests.Bed bed=new ProspectorTests.Bed();
        final Attempts attempts=new Attempts();
        int ids,queries;

        Desk() {
            inventory.setItem(0,new ItemStack(Items.EMERALD,8));
            inventory.setItem(35,new ItemStack(Items.EMERALD,50));
            inventory.setItem(8,new ItemStack(Items.COMPASS,2));
        }

        // A new table session on each click, sharing only the player's inventory and server limits.
        Result buy(int index,int tick) {
            return new Survey(ORIGIN,r->{queries++;return List.of(PIPE);},bed,data->{
                assertEquals(1,data.scale);
                assertEquals(Level.OVERWORLD,data.dimension);
                return new MapId(++ids);
            }).buy(inventory,index,()->attempts.claim(BUYER,tick));
        }
    }

    @Test void closeInFlightStillReceivesOnlyTheChargedInventorySlots() {
        var d=new Desk();
        var view=new Desk();
        var sale=d.buy(DIAMOND,10);
        assertEquals(new MapId(1),sale.chart().get(DataComponents.MAP_ID));
        // The local screen already closed. Its container-id packets will be ignored.
        assertEquals(List.of(0,8,35),sale.debits().stream().map(packet->packet.slot()).toList());
        for(var packet:sale.debits()) {
            view.inventory.setItem(packet.slot(),packet.contents());
        }
        for(int slot=0;slot<36;slot++)
            assertTrue(ItemStack.matches(d.inventory.getItem(slot),view.inventory.getItem(slot)));
        assertTrue(view.inventory.getItem(0).isEmpty());
        assertEquals(1,view.inventory.getItem(8).getCount());
        assertEquals(32,view.inventory.getItem(35).getCount());
        assertTrue(d.buy(DIAMOND,11).debits().isEmpty());
        assertEquals(1,d.ids);
        assertEquals(1,d.inventory.getTimesChanged());
    }

    @Test void oneChargeAcrossStacksAndOneIdEvenOnImmediateReopen() {
        var d=new Desk();
        var result=d.buy(DIAMOND,10);
        var lead=SurveyTable.lead(result.chart());
        assertEquals(ProspectorGuide.Entry.DIAMOND.ore,lead.ore());
        assertTrue(lead.x()<0&&lead.z()<0);
        assertEquals(new MapId(1),result.chart().get(DataComponents.MAP_ID));
        assertTrue(d.inventory.getItem(0).isEmpty());
        assertEquals(32,d.inventory.getItem(35).getCount());
        assertEquals(1,d.inventory.getItem(8).getCount());
        assertEquals(1,d.inventory.getTimesChanged());
        for(int tick=10;tick<30;tick++) {
            var retry=d.buy(tick%2==0?DIAMOND:0,tick);
            assertTrue(retry.chart().isEmpty());
            assertTrue(retry.line().toString().contains(".order.wait"));
        }
        assertEquals(1,d.queries);
        assertEquals(1,d.ids);
        assertEquals(1,d.inventory.getTimesChanged());
        assertEquals(new MapId(2),d.buy(DIAMOND,30).chart().get(DataComponents.MAP_ID));
        assertEquals(6,d.inventory.getItem(35).getCount());
        assertTrue(d.inventory.getItem(8).isEmpty());
    }

    @Test void protectedItemsNeverCountOrPayEvenWhenEarlierInTheInventory() {
        var d=new Desk();
        var inv=d.inventory;
        d.gear.set(EquipmentSlot.OFFHAND,new ItemStack(Items.COMPASS));
        d.gear.set(EquipmentSlot.HEAD,new ItemStack(Items.EMERALD,64));
        var named=new ItemStack(Items.COMPASS);
        named.set(DataComponents.CUSTOM_NAME,Component.literal("Home"));
        var linked=new ItemStack(Items.COMPASS);
        linked.set(DataComponents.LODESTONE_TRACKER,new LodestoneTracker(Optional.of(GlobalPos.of(Level.OVERWORLD,ORIGIN)),true));
        var enchanted=new ItemStack(Items.COMPASS);
        var cost=Enchantment.constantCost(1);
        var def=Enchantment.definition(HolderSet.direct(Items.COMPASS.builtInRegistryHolder()),1,1,cost,cost,1,EquipmentSlotGroup.ANY);
        var enchants=new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
        enchants.set(Holder.direct(Enchantment.enchantment(def).build(Identifier.parse("test:keep"))),1);
        enchanted.set(DataComponents.ENCHANTMENTS,enchants.toImmutable());
        var gems=new ItemStack(Items.EMERALD,64);
        gems.set(DataComponents.CUSTOM_NAME,Component.literal("Keepsake"));
        inv.setItem(0,gems);
        inv.setItem(1,named);
        inv.setItem(2,linked);
        inv.setItem(8,enchanted);
        assertFalse(afford(inv,DIAMOND));
        assertTrue(d.buy(DIAMOND,0).chart().isEmpty());
        inv.setItem(9,new ItemStack(Items.COMPASS));
        inv.setItem(35,new ItemStack(Items.EMERALD,25));
        assertFalse(afford(inv,DIAMOND));
        assertTrue(d.buy(DIAMOND,0).chart().isEmpty());
        assertEquals(0,d.queries);
        assertEquals(0,d.ids);
        inv.getItem(35).grow(1);
        assertTrue(afford(inv,DIAMOND));
        assertFalse(d.buy(DIAMOND,0).chart().isEmpty());
        assertTrue(inv.getItem(9).isEmpty()&&inv.getItem(35).isEmpty());
        for(var item:List.of(named,linked,enchanted,d.gear.get(EquipmentSlot.OFFHAND))) assertEquals(1,item.getCount());
        assertEquals(64,gems.getCount());
        assertEquals(64,d.gear.get(EquipmentSlot.HEAD).getCount());
    }

    @Test void invalidMissingAndReplacedTargetsCannotMintOrCharge() {
        var d=new Desk();
        for(int bad:new int[]{-1,count(),Integer.MAX_VALUE}) {
            assertTrue(icon(bad).isEmpty());
            assertFalse(afford(d.inventory,bad));
            assertTrue(d.buy(bad,0).chart().isEmpty());
        }
        assertEquals(0,d.queries);
        assertTrue(d.buy(15,0).chart().isEmpty()); // Emerald cannot substitute a diamond in the same district.
        assertEquals(2,d.queries);
        assertTrue(d.buy(DIAMOND,1).chart().isEmpty());
        assertEquals(2,d.queries);
        d.bed.blocked=true;
        assertTrue(d.buy(DIAMOND,20).chart().isEmpty());
        d.bed.blocked=false;
        d.bed.mined=true;
        assertTrue(d.buy(DIAMOND,40).chart().isEmpty());
        var seam=new MasterSurveyTests.WorkedSeam();
        seam.replaced=true;
        var survey=new Survey(ORIGIN,seam::bodies,seam,data->fail("minted a stale chart"));
        assertTrue(survey.buy(d.inventory,0,()->true).chart().isEmpty());
        seam.unloaded=true;
        assertTrue(survey.buy(d.inventory,0,()->true).chart().isEmpty());
        assertEquals(0,d.ids);
        assertEquals(0,d.inventory.getTimesChanged());
        assertEquals(8,d.inventory.getItem(0).getCount());
        assertEquals(50,d.inventory.getItem(35).getCount());
        assertEquals(2,d.inventory.getItem(8).getCount());
    }

    @Test void extendedSurveyCanSellOnlyItsNaturalSeam() {
        var d=new Desk();
        var seam=new MasterSurveyTests.WorkedSeam();
        var survey=new Survey(ORIGIN,seam::bodies,seam,data->new MapId(++d.ids));
        var chart=survey.buy(d.inventory,0,()->true).chart();
        var lead=SurveyTable.lead(chart);
        assertEquals(List.of(MineralSurvey.RADIUS,MineralSurvey.EXTENDED),seam.radii);
        assertEquals(ProspectorGuide.Entry.COAL.ore,lead.ore());
        assertEquals(seam.last.getX(),lead.x());
        assertEquals(seam.last.getZ(),lead.z());
        assertEquals(1,d.ids);
        assertTrue(d.inventory.getItem(0).isEmpty());
        assertEquals(48,d.inventory.getItem(35).getCount());
        assertEquals(1,d.inventory.getItem(8).getCount());
    }

    @Test void changedPaymentBeforeCommitDoesNotAllocateAnId() {
        var d=new Desk();
        var survey=new Survey(ORIGIN,r->{
            d.inventory.getItem(8).set(DataComponents.CUSTOM_NAME,Component.literal("Reserved"));
            return List.of(PIPE);
        },d.bed,data->fail("allocated before final payment check"));
        var result=survey.buy(d.inventory,DIAMOND,()->true);
        assertTrue(result.chart().isEmpty());
        assertTrue(result.line().toString().contains(".order.payment"));
        assertEquals(8,d.inventory.getItem(0).getCount());
        assertEquals(50,d.inventory.getItem(35).getCount());
        assertEquals(2,d.inventory.getItem(8).getCount());
    }

    @Test void independentPlayersAndTickWrap() {
        var attempts=new Attempts();
        assertTrue(attempts.claim(BUYER,Integer.MAX_VALUE-9));
        assertTrue(attempts.claim(new UUID(2,1),Integer.MAX_VALUE));
        assertFalse(attempts.claim(new UUID(1,2),Integer.MIN_VALUE+9));
        assertTrue(attempts.claim(BUYER,Integer.MIN_VALUE+10));
    }

    @Test void aDistantUnloadedChartHasTerrainAnExactMarkerAndOnePayment() {
        var d=new Desk();
        var target=new MineralSurvey.Find(ProspectorGuide.ALL.get(DIAMOND).ore,
                new net.minecraft.core.BlockPos(-18030,97,42005),21);
        byte[] colors=new byte[128*128];
        java.util.Arrays.fill(colors,(byte)52);
        var sale=complete(d.inventory,DIAMOND,new Draft(target,colors),(x,z)->null,()->true,map->{
            assertEquals(Level.OVERWORLD,map.dimension);
            assertEquals(1,map.scale);
            assertNotSame(colors,map.colors);
            assertArrayEquals(colors,map.colors);
            assertTrue(SurveyTable.supported(new SurveyTable.Lead(target.ore(),-18030,42005),map));
            return new MapId(++d.ids);
        });
        var lead=SurveyTable.lead(sale.chart());
        assertNotNull(lead);
        assertEquals(target.ore(),lead.ore());
        assertEquals(-18030,lead.x());
        assertEquals(42005,lead.z());
        assertEquals(1,d.ids);
        assertEquals(1,d.inventory.getTimesChanged());
        assertEquals(1,d.inventory.getItem(8).getCount());
        assertEquals(32,d.inventory.getItem(35).getCount());
    }

    @Test void targetsAtPaperSeamsKeepTheExactOreColumnAndAnAlignedTerrainSketch() {
        for(int x:new int[]{-321,-64,191,192,1013}) for(int z:new int[]{-64,59,449}) {
            var d=new Desk();
            var pos=new net.minecraft.core.BlockPos(x,83,z);
            var hit=new MineralSurvey.Find(ProspectorGuide.ALL.get(DIAMOND).ore,pos,24);
            byte[] colors=new byte[128*128];
            int u=64+Math.floorDiv(x-SurveySketch.center(x),2);
            int v=64+Math.floorDiv(z-SurveySketch.center(z),2);
            colors[u+v*128]=25;
            var sale=complete(d.inventory,DIAMOND,new Draft(hit,colors),(cx,cz)->null,()->true,map->{
                assertEquals(SurveySketch.center(x),map.centerX);
                assertEquals(SurveySketch.center(z),map.centerZ);
                assertEquals(0,map.centerX&1);
                assertEquals(0,map.centerZ&1);
                assertTrue(SurveyTable.supported(new SurveyTable.Lead(hit.ore(),x,z),map));
                assertArrayEquals(colors,map.colors);
                return new MapId(++d.ids);
            });
            assertEquals(new SurveyTable.Lead(hit.ore(),x,z),SurveyTable.lead(sale.chart()));
            assertEquals(1,d.ids);
            assertEquals(1,d.inventory.getTimesChanged());
        }
    }

    @Test void neverBillAStaleOrPartialBackgroundResult() {
        var d=new Desk();
        var point=new net.minecraft.core.BlockPos(643,68,811);
        var ore=ProspectorGuide.ALL.get(DIAMOND).ore;
        var ok=new Draft(new MineralSurvey.Find(ore,point,9),new byte[128*128]);
        var wrong=new Draft(new MineralSurvey.Find(ProspectorGuide.ALL.get(0).ore,point,2),ok.sketch());
        var partial=new Draft(ok.target(),new byte[1]);
        for(var bad:new Draft[]{null,wrong,partial}) {
            var report=complete(d.inventory,DIAMOND,bad,(x,z)->fail("no chunk reads"),()->true,map->fail("no save"));
            assertTrue(report.chart().isEmpty());
        }
        d.inventory.getItem(8).set(DataComponents.CUSTOM_NAME,Component.literal("Keep me"));
        var unpaid=complete(d.inventory,DIAMOND,ok,(x,z)->fail("payment changed"),()->true,map->fail("no map"));
        assertTrue(unpaid.chart().isEmpty());
        assertTrue(unpaid.line().toString().contains(".order.payment"));
        assertEquals(0,d.inventory.getTimesChanged());
        assertEquals(50,d.inventory.getItem(35).getCount());
        assertEquals(2,d.inventory.getItem(8).getCount());
    }

    @Test void aClosedChannelStopsCheckoutEvenBeforeDisconnectTeardown() {
        var hit=new MineralSurvey.Find(ProspectorGuide.ALL.get(DIAMOND).ore,ORIGIN,7);
        var draft=new Draft(hit,new byte[128*128]);
        // Close before delivery, close on the first preview lookup, or stay connected.
        for(int closeAt:new int[]{0,1,-1}) {
            var d=new Desk();
            var sale=complete(d.inventory,DIAMOND,draft,(x,z)->{
                d.queries++;
                return null;
            },()->closeAt<0||d.queries<closeAt,map->new MapId(++d.ids));
            boolean paid=closeAt<0;
            assertEquals(paid?1:2,d.inventory.getItem(8).getCount());
            assertEquals(closeAt==0?0:256,d.queries);
            assertEquals(paid,!sale.chart().isEmpty());
            assertEquals(paid?1:0,d.ids);
            assertEquals(paid?1:0,d.inventory.getTimesChanged());
            assertEquals(paid?0:8,d.inventory.getItem(0).getCount());
            assertEquals(paid?32:50,d.inventory.getItem(35).getCount());
        }
    }

    @Test void searchRunsOffThreadAndCanBeAbandonedBeforeItCompletes() throws Exception {
        var main=Thread.currentThread();
        var started=new java.util.concurrent.CountDownLatch(1);
        var finish=new java.util.concurrent.CountDownLatch(1);
        var stopped=new java.util.concurrent.CountDownLatch(1);
        var thread=new java.util.concurrent.atomic.AtomicReference<Thread>();
        var sawCancel=new java.util.concurrent.atomic.AtomicBoolean();
        var pending=new Pending(0,stop->{
            thread.set(Thread.currentThread());
            started.countDown();
            try {
                finish.await(5,java.util.concurrent.TimeUnit.SECONDS);
                sawCancel.set(stop.getAsBoolean());
            } catch(InterruptedException e) {throw new AssertionError(e);}
            finally {stopped.countDown();}
            return null;
        });
        try {
            assertFalse(pending.ready());
            assertTrue(started.await(3,java.util.concurrent.TimeUnit.SECONDS));
            assertNotSame(main,thread.get());
            assertFalse(pending.ready());
            pending.cancel();
        } finally {finish.countDown();}
        assertTrue(stopped.await(3,java.util.concurrent.TimeUnit.SECONDS));
        assertTrue(sawCancel.get());
        assertTrue(pending.ready());
        assertNull(pending.result());
    }
}
