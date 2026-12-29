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

    @Test void bandedStoneAndSkarnCompareOnlyTheReadersKnownMetals() throws IOException {
        var bands=Identifier.parse("realistic_worldgen:jaspilite");
        var contact=Identifier.parse("realistic_worldgen:skarn");
        var lang=JsonParser.parseString(Files.readString(Path.of(
                "src/main/resources/assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        var tip=lang.get("guide.realistic_worldgen.match.iron").getAsString();
        assertTrue(tip.contains("jaspilite")&&tip.contains("skarn"));
        for(var stone:List.of(bands,contact)) {
            assertNull(SampleCatalog.family(stone));
            assertTrue(ProspectorGuide.Entry.IRON.hosts.contains(stone));
            assertNull(ribNote(stone,null,Set.of()));
            assertNull(ribNote(stone,stone,SampleCatalog.ids()));
            for(String name:List.of("other:jaspilite","other:skarn","realistic_worldgen:polished_jaspilite",
                    "realistic_worldgen:skarn_tungsten_ore","minecraft:iron_nugget","minecraft:copper_nugget",
                    "minecraft:written_book","realistic_worldgen:hand_lens","minecraft:calcite")) {
                var wrong=Identifier.parse(name);
                assertNull(ribNote(stone,wrong,Set.of()));
                assertNull(ribNote(wrong,stone,SampleCatalog.ids()));
            }
        }
        for(var known:List.of(Set.of("silver"),Set.of("iron"),Set.of("copper"),Set.of("iron","copper"))) {
            String key=ribNote(bands,contact,known);
            assertEquals(key,ribNote(contact,bands,known));
            assertTrue(key.startsWith("rib.")); // Revalidate late table reports against both slots.
            String note=lang.get("menu.realistic_worldgen.prospector."+key).getAsString().toLowerCase(Locale.ROOT);
            assertTrue(note.contains("jaspilite")&&note.contains("skarn"));
            assertEquals(known.contains("iron"),note.contains("iron"));
            assertEquals(known.contains("copper"),note.contains("copper"));
            assertFalse(note.contains("silver")||note.contains("lodestone"));
        }
        assertEquals("rib.banded_contact",ribNote(bands,contact,Set.of()));
        assertEquals("rib.banded_both",ribNote(bands,contact,SampleCatalog.ids()));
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
