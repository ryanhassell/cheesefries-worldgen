package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlacerTier;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RiverSilverLootTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private List<JsonObject> outcomes(String path) throws IOException {
        try(var src=getClass().getResourceAsStream("/data/realistic_worldgen/loot_table/"+path+".json")) {
            assertNotNull(src,path);
            var table=JsonParser.parseString(new String(src.readAllBytes(),StandardCharsets.UTF_8)).getAsJsonObject();
            assertEquals("minecraft:archaeology",table.get("type").getAsString());
            var pools=table.getAsJsonArray("pools");
            assertEquals(1,pools.size());
            var pool=pools.get(0).getAsJsonObject();
            assertEquals(1,pool.get("rolls").getAsInt());
            var slots=new ArrayList<JsonObject>();
            for(var element:pool.getAsJsonArray("entries")) {
                var entry=element.getAsJsonObject();
                int weight=entry.remove("weight").getAsInt();
                assertTrue(weight>0);
                for(int i=0;i<weight;i++) slots.add(entry);
            }
            assertEquals(100,slots.size());
            return slots;
        }
    }

    @Test void everySeededGoldOutcomeStaysInPlaceAndOnlyFlintCanChange() throws IOException {
        for(var tier:PlacerTier.values()) {
            var old=PlacerLoot.of(tier);
            var silver=PlacerLoot.natural(tier,1,37,-3,68,5);
            assertEquals(old.identifier().getPath()+"_silver",silver.identifier().getPath());
            var a=outcomes(old.identifier().getPath());
            var b=outcomes(silver.identifier().getPath());
            int changed=0;
            for(int i=0;i<100;i++) if(!a.get(i).equals(b.get(i))) {
                assertEquals("minecraft:flint",a.get(i).get("name").getAsString());
                assertEquals("realistic_worldgen:silver_nugget",b.get(i).get("name").getAsString());
                assertEquals(2,b.get(i).size());
                changed++;
            }
            assertEquals(8,changed);
        }
    }

    @Test void noSupplyNeverSelectsASilverTableAndFinerReachesRemainASubset() {
        int near=0,far=0;
        var tier=PlacerTier.LEAN;
        var base=PlacerLoot.of(tier);
        for(int x=-512;x<512;x++) {
            assertSame(base,PlacerLoot.natural(tier,0,42,x,81,-8));
            var rich=PlacerLoot.natural(tier,179/255.0,42,x,81,-8);
            var weak=PlacerLoot.natural(tier,13/255.0,42,x,81,-8);
            if(rich!=base) near++;
            if(weak!=base) {assertSame(rich,weak);far++;}
            assertSame(rich,PlacerLoot.natural(tier,179/255.0,42,x,81,-8));
        }
        assertTrue(near>600&&near<830);
        assertTrue(far>20&&far<100);
    }

    @Test void partiallyBrushedItemsOverridePendingTablesAndPlacedBlocksUseTheDefault() {
        var pos=new BlockPos(-7,68,1);
        var special=PlacerLoot.natural(PlacerTier.POCKET,1,8,-7,68,1);
        var before=GoldPanning.gildedSource(false,special,843,PlacerLoot.LEAN,pos);
        assertSame(special,before.table());
        assertEquals(843,before.seed());
        assertEquals(GoldPanning.Origin.HELD,GoldPanning.gildedSource(true,special,843,PlacerLoot.LEAN,pos).origin());
        assertSame(PlacerLoot.LEAN,GoldPanning.gildedSource(false,null,843,PlacerLoot.LEAN,pos).table());
        assertSame(PlacerLoot.POCKET,GoldPanning.gildedSource(false,PlacerLoot.POCKET,843,PlacerLoot.LEAN,pos).table());
    }
}
