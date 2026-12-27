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
}
