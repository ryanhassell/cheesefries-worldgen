package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PanYield;
import org.realisticworldgen.planet.PlacerGold;
import org.realisticworldgen.planet.PlacerHost;
import org.realisticworldgen.planet.PlacerTier;

import static org.junit.jupiter.api.Assertions.*;

class RichGildedTests {
    private static final Path ASSETS=Path.of("src/main/resources/assets/realistic_worldgen");
    // Approved PNGs at ab7e4ae0, patterns a through d, dusted 0 through 3 for each.
    private static final Map<String,String> ART=Map.of(
            "sand","161065b814c3fe08780719ffe2b0563733a484f916113724bada779a033fb5dc",
            "red_sand","8ee39e737125b48aa2e8dfcc668aa6ced6a2b7577a2ab897bd4ddf6223598473",
            "gravel","3cead29ae4cc1faea4bd6d56cea7bdb064623aa426ff7c236c4f55769780f2c5",
            "mud","2a603dde868ab96eaac786a28676902d58108f3366d82b26d8528c8d8e4bb5df",
            "clay","17683b08f3b37d017998462ac0515e03ab567c212dae445ca661ba685f9474ef",
            "cobblestone","adfef7ff355e63a59e4ed5bcd403ad1c51ea10c061af8249bbc92753fa2abec9",
            "black_sand","c42928a1deb81735aab7b56307cd3ad5b57e17d7ced3571d6809d2824a3820eb");

    private static JsonObject json(String path) throws IOException {
        return JsonParser.parseString(Files.readString(ASSETS.resolve(path+".json"))).getAsJsonObject();
    }

    @Test void denseFlecksUseTheFreshHostNotTheLootRoll() {
        for(double value:new double[]{0,Math.nextDown(PanYield.RICH),PanYield.RICH,1}) {
            var read=new PlacerGold.Reading(.9,0,PlacerGold.Fining.PROXIMAL,null,PlacerGold.Trap.LEE,
                    0,1,1,value,0,1,0,1,0);
            assertEquals(value>=PanYield.RICH,DepositBlocks.denseGold(read,PlacerHost.COARSE));
            assertEquals(value>=PanYield.RICH,DepositBlocks.denseGold(read,PlacerHost.BLACK_SAND));
            assertFalse(DepositBlocks.denseGold(read,PlacerHost.SAND));
            assertTrue(DepositBlocks.denseGold(read,PlacerHost.FINE));
            assertEquals(PlacerTier.LEAN,PlacerGold.tier(read,PlacerHost.FINE,0));
            for(var host:PlacerHost.values())
                assertEquals(PanYield.colour(PanYield.rEff(read,host,1))==PanYield.Colour.RICH,
                        DepositBlocks.denseGold(read,host));
        }
    }

    @Test void bothLooksKeepTheSameRotationsWeightsAndFourPatternsAtEveryStage() throws IOException {
        for(String host:ART.keySet()) {
            var variants=json("blockstates/gilded_"+host).getAsJsonObject("variants");
            assertEquals(8,variants.size(),host);
            for(int stage=0;stage<4;stage++) {
                var base="dusted="+stage+",rich=";
                var sparse=variants.getAsJsonArray(base+"false");
                var dense=variants.getAsJsonArray(base+"true");
                assertEquals(sparse.size(),dense.size());
                var names=new HashSet<String>();
                for(int i=0;i<sparse.size();i++) {
                    var expected=sparse.get(i).getAsJsonObject().deepCopy();
                    var model=expected.get("model").getAsString();
                    names.add(model);
                    expected.addProperty("model",model.replace("block/gilded_","block/rich_gilded_"));
                    assertEquals(expected,dense.get(i),model);
                }
                assertEquals(4,names.size());
                for(char pattern='a';pattern<='d';pattern++)
                    assertTrue(names.contains("realistic_worldgen:block/gilded_"+host+"_"+pattern+"_"+stage));
            }
        }
        var marmot=json("blockstates/gilded_gravel_lean").getAsJsonObject("variants");
        assertEquals(4,marmot.size());
        assertFalse(marmot.toString().contains("rich"));
    }

    @Test void everyDenseModelUsesTheSelectedArtIncludingOriginalRedSand() throws Exception {
        for(String host:ART.keySet()) {
            var digest=MessageDigest.getInstance("SHA-256");
            for(char pattern='a';pattern<='d';pattern++) for(int stage=0;stage<4;stage++) {
                String block="block/rich_gilded_"+host+"_"+pattern+"_"+stage;
                var model=json("models/"+block);
                assertEquals("minecraft:block/cube_all",model.get("parent").getAsString());
                assertEquals("realistic_worldgen:"+block,model.getAsJsonObject("textures").get("all").getAsString());
                digest.update(Files.readAllBytes(ASSETS.resolve("textures/"+block+".png")));
            }
            assertEquals(ART.get(host),HexFormat.of().formatHex(digest.digest()),host);
        }
    }
}
