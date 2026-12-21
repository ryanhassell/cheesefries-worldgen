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

import static org.junit.jupiter.api.Assertions.*;

class SurveyLensTests {
    static final String KEY="message.realistic_worldgen.hand_lens.";

    @BeforeAll static void setup() {ProspectorTests.setup();}

    @Test void aRenamedPurchaseComparesOnlyTheOreEvenAfterMining() {
        var bed=new ProspectorTests.Bed();
        var sale=ProspectorTests.offer(bed);
        var map=sale.assemble();
        map.set(DataComponents.CUSTOM_NAME,Component.literal("Tin"));
        var saved=map.copy();
        var name=Component.literal("Diamond");
        var label=Component.literal("Serpentinite Diamond Ore");
        bed.mined=true;
        bed.chunks=bed.reads=0;
        var lead=SurveyTable.lead(map);
        assertNotNull(lead);
        assertEquals(Component.translatable(KEY+"same",name,label),HandLensItem.oreLine(name,label,Ore.DIAMOND,lead));
        assertEquals(Component.translatable(KEY+"same",name,label),
                HandLensItem.oreLine(name,label,Ore.DIAMOND,SurveyTable.lead(sale.assemble())));
        var tin=Component.literal("Cassiterite");
        var host=Component.literal("Greisen Tin Ore");
        assertEquals(Component.translatable(KEY+"other",tin,Component.translatable("map.realistic_worldgen.prospector.tin"),
                        Component.translatable("map.realistic_worldgen.prospector.diamond")),
                HandLensItem.oreLine(tin,host,Ore.TIN,lead));
        assertEquals(0,bed.chunks+bed.reads);
        assertTrue(ItemStack.matches(saved,map));
        assertEquals(0,sale.getUses());
    }

    @Test void ordinaryReadingsRemainForNonSurveyOresAndMissingMarkers() {
        var map=ProspectorTests.offer(new ProspectorTests.Bed()).assemble();
        var lead=SurveyTable.lead(map);
        var name=Component.literal("Sample");
        var label=Component.literal("Ore label");
        var ordinary=Component.translatable(KEY+"ore",name,label);
        for(var ore:new Ore[]{null,Ore.URANIUM,Ore.LIGNITE,Ore.ANTHRACITE})
            assertEquals(ordinary,HandLensItem.oreLine(name,label,ore,lead));
        map.remove(DataComponents.MAP_DECORATIONS);
        assertEquals(ordinary,HandLensItem.oreLine(name,label,Ore.DIAMOND,SurveyTable.lead(map)));
    }

    @Test void guideNamesBothVeinRocksAndHasAllComparisonLabels() throws IOException {
        var file=Path.of("src/main/resources/assets/realistic_worldgen/lang/en_us.json");
        var lang=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        assertTrue(lang.get("tooltip.realistic_worldgen.hand_lens.map").getAsString().contains("off hand"));
        assertTrue(lang.get(KEY+"greisen").getAsString().contains("cassiterite"));
        assertTrue(lang.get(KEY+"calcite").getAsString().contains("gold or silver"));
        for(String id:new String[]{"same","other","host"}) {
            var line=lang.get(KEY+id).getAsString();
            assertTrue(line.contains("%1$s")&&line.contains("%2$s"));
            assertEquals(!id.equals("same"),line.contains("%3$s"));
        }
        for(var ore:Ore.values()) if(MineralSurvey.District.forOre(ore)!=null)
            assertTrue(lang.has("map.realistic_worldgen.prospector."+ore.id()));
    }
}
