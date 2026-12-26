package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static net.minecraft.world.InteractionHand.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.ProspectorGuide.Entry.*;

class MasterChartsTests {
    @BeforeAll static void setup() {ProspectorGuideTests.setup();}

    private static ItemStack guide() {
        return ProspectorGuideTests.reload(ProspectorGuideTests.add(COAL,ProspectorGuideTests.plain()));
    }

    private static MapItemSavedData map(ItemStack stack) {
        var lead=SurveyTable.lead(stack);
        return MapItemSavedData.createFresh(lead.x(),lead.z(),(byte)1,true,true,Level.OVERWORLD);
    }

    private static Component line(String key,Object... args) {
        return Component.translatable(SurveyOrder.KEY+key,args);
    }

    private static MerchantOffer supplies() {
        return new MerchantOffer(new ItemCost(Items.EMERALD,5),Optional.empty(),new ItemStack(Items.COMPASS),6,15,.05f);
    }

    @Test void guideDoesNotReplaceASpecimenOrAChart() {
        var compass=new ItemStack(Items.COMPASS);
        var book=guide();
        assertTrue(MasterCharts.accepts(compass,book,MAIN_HAND));
        assertFalse(MasterCharts.accepts(compass,book,OFF_HAND));
        assertFalse(MasterCharts.accepts(book,compass,MAIN_HAND));
        assertFalse(MasterCharts.accepts(compass,ProspectorGuideTests.plain(),MAIN_HAND));
        assertFalse(MasterCharts.accepts(new ItemStack(Items.FILLED_MAP),book,MAIN_HAND));
        assertNull(SurveyOrder.sample(compass,book,MAIN_HAND));
        var iron=new ItemStack(Items.RAW_IRON);
        assertFalse(MasterCharts.accepts(compass,iron,MAIN_HAND));
        assertEquals(IRON.ore,SurveyOrder.sample(compass,iron,MAIN_HAND));
    }

    @Test void previousMasterKeepsHisTradeRowsUsesAndDiscountThroughAdviceAndPayment() {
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
        var book=guide();
        var before=book.copy();
        var journal=ProspectorGuide.read(book);
        for(int i=0;i<3;i++)
            assertEquals(line("page",3,DIAMOND.nameLabel()),
                    MasterCharts.suggest(rows,journal,ProspectingLog.EMPTY,MasterChartsTests::map));
        assertEquals(snapshot,MerchantOffers.CODEC.encodeStart(ops,rows).getOrThrow());
        assertTrue(ItemStack.matches(before,book));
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
        assertEquals(DIAMOND.ore,SurveyTable.lead(bought).ore());
        assertEquals(stock.getLast().getResult().get(DataComponents.MAP_ID),bought.get(DataComponents.MAP_ID));
        assertEquals(2,sale.getUses());
        assertEquals(-3,sale.getSpecialPriceDiff());
    }

    @Test void eachPlayerSkipsOnlyTheirOwnLoggedMineralAndArea() {
        var rows=List.of(new MasterSurveyTests.Field().listing(2),ProspectorTests.offer(new ProspectorTests.Bed()));
        var diamond=SurveyTable.lead(rows.getLast().getResult());
        var coal=SurveyTable.lead(rows.getFirst().getResult());
        var book=ProspectorGuide.read(guide());
        var log=new ProspectingLog(List.of(
                new ProspectingLog.Site("diamond","minecraft:overworld",diamond.x()-65,diamond.z()),
                new ProspectingLog.Site("diamond","minecraft:the_nether",diamond.x(),diamond.z()),
                new ProspectingLog.Site("coal","minecraft:overworld",diamond.x(),diamond.z())));
        var found=log.discover(new ProspectingLog.Site("diamond","minecraft:overworld",diamond.x()+64,diamond.z()));
        assertEquals(line("another",1,COAL.nameLabel()),MasterCharts.suggest(rows,book,found,MasterChartsTests::map));
        assertEquals(line("page",2,DIAMOND.nameLabel()),MasterCharts.suggest(rows,book,log,MasterChartsTests::map));
        var both=found.discover(new ProspectingLog.Site("coal","minecraft:overworld",coal.x(),coal.z()));
        assertEquals(line("familiar"),MasterCharts.suggest(rows,book,both,MasterChartsTests::map));
        assertEquals(3,log.sites().size());
        assertEquals(4,found.sites().size());
    }

    @Test void noCreationOrRefillForMissingInvalidOrSpentStock() {
        var book=ProspectorGuide.read(guide());
        var history=ProspectingLog.EMPTY;
        var empty=Component.translatable("message.realistic_worldgen.prospecting_table.restock");
        assertEquals(line("speak"),MasterCharts.suggest(null,book,history,m->fail()));
        assertEquals(line("empty"),MasterCharts.suggest(List.of(),book,history,m->fail()));
        assertEquals(empty,MasterCharts.suggest(List.of(supplies()),book,history,m->fail()));
        var coal=new MasterSurveyTests.Field().listing(2);
        var wrongCost=new MerchantOffer(new ItemCost(Items.EMERALD),Optional.empty(),coal.assemble(),1,1,.05f);
        assertEquals(empty,MasterCharts.suggest(List.of(wrongCost,SurveyOrderTests.blank()),book,history,m->fail()));
        assertEquals(line("unreadable"),MasterCharts.suggest(List.of(coal),book,history,m->null));
        assertEquals(line("unreadable"),MasterCharts.suggest(List.of(coal),book,history,
                m->MapItemSavedData.createFresh(0,0,(byte)1,true,true,Level.NETHER)));
        assertEquals(line("unavailable"),MasterCharts.suggest(Collections.nCopies(33,coal),book,history,m->fail()));
        coal.setToOutOfStock();
        assertEquals(line("wait"),MasterCharts.suggest(List.of(coal),book,history,m->fail()));
        assertTrue(coal.isOutOfStock());
        assertEquals(line("page",2,DIAMOND.nameLabel()),MasterCharts.suggest(
                List.of(coal,ProspectorTests.offer(new ProspectorTests.Bed())),book,history,MasterChartsTests::map));
    }

    @Test void promptsFitExistingLocalisation() throws IOException {
        var lang=JsonParser.parseString(Files.readString(Path.of("src/main/resources/assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        for(String key:List.of("page","another","master","edition","speak","empty","unreadable","wait","familiar","unavailable","owner","busy"))
            assertTrue(lang.has(SurveyOrder.KEY+key),key);
        assertTrue(lang.get(SurveyOrder.KEY+"sample").getAsString().contains("guide"));
    }
}
