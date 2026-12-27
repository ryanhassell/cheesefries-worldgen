package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.ProspectorGuide.*;
import static org.realisticworldgen.fabric.ProspectorGuide.Supplement.*;
import static org.realisticworldgen.fabric.ProspectorGuideTests.*;

class FieldFindTests {
    private record Case(Supplement find,String host,String face) {}
    private static final List<Case> CASES=List.of(
            new Case(PENTLANDITE,"gabbro","gabbro_nickel_ore"),
            new Case(ILMENITE,"anorthosite","anorthosite_titanium_ore"),
            new Case(APATITE,"phosphorite","phosphorite_apatite_ore"),
            new Case(SCHEELITE,"skarn","skarn_tungsten_ore"));

    @BeforeAll static void init() {ProspectorGuideTests.setup();}

    private static Identifier id(String path) {return Identifier.parse("realistic_worldgen:"+path);}

    @Test void referencePagesRequireTheirOwnRecordedSpecimenAndCorrectRock() {
        for(var c:CASES) {
            assertEquals(List.of(id(c.host)),c.find.hosts);
            var waiting=GuideFindTests.record(c.find,plain());
            assertEquals(Set.of(c.find),read(waiting).finds());
            assertTrue(read(waiting).samples().isEmpty());
            assertTrue(read(waiting).matched().isEmpty());
            for(var other:CASES) {
                var result=examine(null,id(other.host),waiting);
                if(other!=c) {
                    assertTrue(result.replacement().isEmpty());
                    continue;
                }
                var saved=reload(result.replacement());
                assertEquals(Set.of(c.find),read(saved).compared());
                assertEquals(0,read(saved).pairs());
                assertTrue(examine(null,id(c.host),saved).replacement().isEmpty());
                assertTrue(recordFind(c.find,saved).replacement().isEmpty());
            }
            assertTrue(read(waiting).compared().isEmpty());
            assertTrue(examine(null,id(c.face),waiting).replacement().isEmpty());
        }
        assertEquals(19,ProspectorOrders.count());
        assertTrue(ProspectorOrders.icon(19).isEmpty());
        assertEquals(0,ProspectorOrders.price(19));
    }

    @Test void aSharedSkarnCreditsOnlyRecordedPages() {
        var book=GuideFindTests.record(SCHEELITE,add(Entry.COPPER,plain()));
        var result=examine(null,id("skarn"),book);
        var saved=read(reload(result.replacement()));
        assertEquals(Set.of(Entry.COPPER),saved.matched());
        assertEquals(Set.of(SCHEELITE),saved.compared());
        assertEquals(0,saved.pairs());
        assertNull(rockNote(id("skarn")));
        assertNull(HandLensItem.fieldNote(id("skarn"),false));
    }

    @Test void allFieldFacesShareOneUngradedResponseRegardlessOfHostOrMiningTier() throws IOException {
        var file=Path.of("src/main/resources/data/realistic_worldgen/tags/block/field_mineral_faces.json");
        var values=JsonParser.parseString(Files.readString(file)).getAsJsonObject().getAsJsonArray("values");
        var tagged=new HashSet<Identifier>();
        for(var value:values) assertTrue(tagged.add(Identifier.parse(value.getAsString())));
        var expected=new HashSet<Identifier>();
        for(var c:CASES) assertTrue(expected.add(id(c.face)));
        for(var sample:AdditionalMinerals.ids()) {
            var host=AdditionalMinerals.host(sample);
            assertTrue(expected.add(id(host+"_"+sample+"_ore")));
            assertNull(HandLensItem.fieldNote(id(sample),true));
            assertNotSame(LensCue.Tier.CLEAR,HandLensItem.fieldNote(id(host),true));
        }
        assertEquals(20,expected.size());
        assertEquals(expected,tagged);
        for(var face:expected) {
            assertSame(LensCue.Tier.CLEAR,HandLensItem.fieldNote(face,tagged.contains(face)),face.toString());
            assertNull(HandLensItem.fieldNote(face,false));
            assertNull(HandLensItem.fieldNote(Identifier.parse("other:"+face.getPath()),true));
        }
        assertNull(HandLensItem.fieldNote(id("granite_decoy_ore"),false));
        assertNull(HandLensItem.fieldNote(Identifier.parse("minecraft:gold_ore"),true));
    }

    @Test void facesShareOneSignalWhileBooksKeepTheirOwnRockLabels() throws IOException {
        var lang=JsonParser.parseString(Files.readString(Path.of(
                "src/main/resources/assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        assertTrue(lang.get(KEY+"expanded").getAsString().contains("%4$s/24  Fits %5$s/24"));
        assertTrue(lang.has(KEY+"rock_book"));
        for(var c:CASES) {
            assertTrue(lang.has(c.find.title));
            var name="block.realistic_worldgen."+c.face;
            assertTrue(lang.has(name));
            assertSame(LensCue.Tier.CLEAR,HandLensItem.fieldNote(id(c.face),true));
            assertFalse(fieldRock(id(c.face)));
            assertNull(HandLensItem.fieldNote(Identifier.parse("other:"+c.face),true));
            assertNull(HandLensItem.fieldNote(c.find.item,false));
            assertFalse(fieldRock(Identifier.parse("other:"+c.host)));
            if(c.find!=SCHEELITE) {
                assertTrue(lang.has(KEY+"rock."+c.host));
                assertSame(LensCue.Tier.NEUTRAL,HandLensItem.fieldNote(id(c.host),false));
            }
        }
        for(var path:List.of("skarn_iron_ore","massive_chromite","nickel_ingot","pentlandite","granite"))
            assertNull(HandLensItem.fieldNote(id(path),false));
    }
}
