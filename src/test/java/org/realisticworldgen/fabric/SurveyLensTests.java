package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposits.Ore;
import org.realisticworldgen.fabric.LensCue.Tier;

import static org.junit.jupiter.api.Assertions.*;

class SurveyLensTests {
    @BeforeAll static void setup() {ProspectorTests.setup();}

    @Test void aRenamedPurchaseComparesOnlyTheOreEvenAfterMining() {
        var bed=new ProspectorTests.Bed();
        var sale=ProspectorTests.offer(bed);
        var map=sale.assemble();
        map.set(DataComponents.CUSTOM_NAME,Component.literal("Tin"));
        var saved=map.copy();
        bed.mined=true;
        bed.chunks=bed.reads=0;
        var lead=SurveyTable.lead(map);
        assertNotNull(lead);
        assertSame(Tier.CLEAR,HandLensItem.oreTier(Ore.DIAMOND,lead));
        assertSame(Tier.CLEAR,HandLensItem.oreTier(Ore.DIAMOND,SurveyTable.lead(sale.assemble())));
        assertSame(Tier.NEUTRAL,HandLensItem.oreTier(Ore.TIN,lead));
        assertEquals(0,bed.chunks+bed.reads);
        assertTrue(ItemStack.matches(saved,map));
        assertEquals(0,sale.getUses());
    }

    @Test void ordinaryReadingsRemainForNonSurveyOresAndMissingMarkers() {
        var map=ProspectorTests.offer(new ProspectorTests.Bed()).assemble();
        var lead=SurveyTable.lead(map);
        for(var ore:new Ore[]{null,Ore.URANIUM,Ore.LIGNITE,Ore.ANTHRACITE})
            assertSame(Tier.CLEAR,HandLensItem.oreTier(ore,lead));
        map.remove(DataComponents.MAP_DECORATIONS);
        assertSame(Tier.CLEAR,HandLensItem.oreTier(Ore.DIAMOND,SurveyTable.lead(map)));
    }

    @Test void purchasedMapsKeepTheirOwnNamesButSurveyGradesNeverEncodeASpecies() throws IOException {
        var file=Path.of("src/main/resources/assets/realistic_worldgen/lang/en_us.json");
        var lang=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        var lead=SurveyTable.lead(ProspectorTests.offer(new ProspectorTests.Bed()).assemble());
        assertNotNull(lead);
        for(var ore:Ore.values()) {
            assertSame(Tier.CLEAR,HandLensItem.oreTier(ore,null));
            if(MineralSurvey.District.forOre(ore)!=null)
                assertSame(ore==lead.ore()?Tier.CLEAR:Tier.NEUTRAL,HandLensItem.oreTier(ore,lead));
        }
        for(var ore:Ore.values()) if(MineralSurvey.District.forOre(ore)!=null)
            assertTrue(lang.has("map.realistic_worldgen.prospector."+ore.id()));
    }
}
