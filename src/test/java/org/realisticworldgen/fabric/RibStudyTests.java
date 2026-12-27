package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.ProspectorMenu.ribNote;

class RibStudyTests {
    private static final Identifier RIDGE=Identifier.parse("realistic_worldgen:quartzite");
    private static final Identifier GREISEN=Identifier.parse("realistic_worldgen:greisen");
    private static final Identifier CALCITE=Identifier.parse("minecraft:calcite");

    @BeforeAll static void setup() { ProspectorTests.setup(); }

    @Test void onlyPlainRocksAndTheTwoContactsWork() {
        for(var stone:List.of(RIDGE,GREISEN,CALCITE)) {
            assertNull(SampleCatalog.family(stone));
            assertEquals("rib."+stone.getPath(),ribNote(stone,null,Set.of()));
            assertNull(ribNote(stone,stone,Set.of()));
            for(var name:List.of("other:greisen","other:quartzite","realistic_worldgen:calcite",
                    "realistic_worldgen:crusted_quartzite","realistic_worldgen:greisen_tin_ore",
                    "realistic_worldgen:calcite_silver_ore","realistic_worldgen:raw_tin","minecraft:gold_nugget",
                    "minecraft:written_book","minecraft:filled_map","realistic_worldgen:hand_lens")) {
                var item=Identifier.parse(name);
                assertNull(ribNote(item,null,Set.of()));
                assertNull(ribNote(stone,item,Set.of()));
                assertNull(ribNote(item,stone,SampleCatalog.ids()));
            }
        }
        assertNull(ribNote(GREISEN,CALCITE,Set.of()));
        assertNull(ribNote(CALCITE,GREISEN,Set.of()));
    }

    @Test void bothOrdersOnlyNameRelevantPersonalDiscoveries() throws IOException {
        var lang=JsonParser.parseString(Files.readString(Path.of(
                "src/main/resources/assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        var keys=new HashSet<String>();
        var families=List.of("tin","silver","gold");
        for(int mask=0;mask<8;mask++) {
            var known=new HashSet<String>();
            for(int i=0;i<3;i++) if((mask&(1<<i))!=0) known.add(families.get(i));
            for(var stone:List.of(RIDGE,GREISEN,CALCITE)) {
                for(boolean pair:List.of(false,true)) {
                    if(pair&&stone.equals(RIDGE)) continue;
                    String key=ribNote(stone,pair?RIDGE:null,known);
                    assertNotNull(key);
                    if(pair)assertEquals(key,ribNote(RIDGE,stone,known));
                    keys.add(key);
                    var line=lang.get("menu.realistic_worldgen.prospector."+key).getAsString().toLowerCase(Locale.ROOT);
                    assertFalse(line.isBlank());
                    for(String family:families) {
                        boolean mention=pair&&known.contains(family)&&(stone.equals(GREISEN)==family.equals("tin"));
                        assertEquals(mention,line.matches(".*\\b"+family+"\\b.*"),line);
                    }
                    if(!known.contains("tin"))assertFalse(line.contains("cassiterite"));
                }
            }
        }
        assertEquals(9,keys.size());
    }
}
