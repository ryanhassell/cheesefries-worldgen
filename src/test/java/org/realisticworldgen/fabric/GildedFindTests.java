package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.FieldSurvey.Sample;
import org.realisticworldgen.planet.Deposits.Ore;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.FieldSurvey.Clue.*;
import static org.realisticworldgen.fabric.GildedFind.*;

class GildedFindTests {
    @BeforeAll static void setup() {ProspectorTests.setup();}
    static ItemStack blank() {return new ItemStack(Items.COMPASS);}

    @Test void closedFacesNeverRequestTheBlockEntity() {
        var line=compare(ItemStack.EMPTY,Blocks.SUSPICIOUS_GRAVEL.defaultBlockState(),BlockPos.ZERO,Direction.UP,
                ItemStack.EMPTY,()->fail("closed bed"));
        assertEquals(text("brush"),line.line());
        assertTrue(line.metal().isEmpty());
    }

    @Test void aCopiedSilverFindIdentifiesTheItemWithoutLocatingItsSource() {
        // Vanilla bootstrap carriers, as in RiverGuideTests. Both brush and pan have
        // already identified the metal when they pass the find to this journal step.
        var item=new ItemStack(Items.COMPASS);
        var name=Component.translatable("item.realistic_worldgen.silver_nugget");
        item.set(net.minecraft.core.component.DataComponents.ITEM_NAME,name);
        var copy=GildedBlock.River.markCopy(net.minecraft.core.component.DataComponentMap.EMPTY);
        for(String action:List.of("paler","silver","recovered")) {
            var lens=blank();
            var at=new BlockPos(16,80,0);
            for(var first:List.of(new Sample(FLECKS,at),new Sample(PAN_SILVER,8,0))) {
                FieldSurvey.save(lens,new FieldSurvey.Notes(first,null));
                var before=lens.copy();
                assertEquals(name,silver(item,GildedBlock.River.copied(copy),lens,at,text(action)));
                assertTrue(ItemStack.matches(before,lens));
                assertNull(ProspectorGuide.riverEntry(FieldSurvey.read(lens)));
            }
        }
        assertEquals(1,item.getCount());
    }

    @Test void silverHasNoBorrowedFiningAndCannotVerifyItself() {
        var first=new Sample(BED_SILVER,-9,4);
        assertEquals(first,Sample.load(first.save()));
        assertTrue(first.label().toString().contains("kind.bed_silver"));
        var bogus=first.save();
        bogus.putString("grain","COARSE");
        assertNull(Sample.load(bogus));
        for(var kind:List.of(PAN_SILVER,BED_SILVER)) {
            var lens=blank();
            FieldSurvey.record(lens,first);
            for(int step:new int[]{0,1,7,193}) {
                FieldSurvey.record(lens,new Sample(kind,-9+step,4));
                assertNull(FieldSurvey.read(lens).second());
            }
            FieldSurvey.record(lens,new Sample(kind,-1,4));
            var notes=FieldSurvey.read(lens);
            assertTrue(notes.river());
            assertEquals(0,notes.sorting());
            assertEquals(Ore.SILVER,notes.target());
            FieldSurvey.record(lens,new Sample(CALCITE,15,4));
            assertEquals(CALCITE,FieldSurvey.read(lens).anchor().clue());
        }
    }

    @Test void eitherOrderCanConnectTheBedToIndependentPhysicalEvidence() {
        for(var sign:List.of(WIRY,SILVER,CALCITE)) {
            var lens=blank();
            var bed=new Sample(BED_SILVER,0,0);
            var land=new Sample(sign,0,192);
            FieldSurvey.record(lens,bed);
            FieldSurvey.record(lens,land);
            var notes=FieldSurvey.read(lens);
            assertEquals(Ore.SILVER,notes.target());
            assertEquals(land,notes.anchor());
            assertTrue(notes.local(new BlockPos(48,60,192)));
            assertFalse(notes.local(new BlockPos(49,60,192)));
            if(sign==CALCITE) continue; // Bare vein rock cannot initiate a survey.
            var other=blank();
            FieldSurvey.record(other,land);
            FieldSurvey.record(other,bed);
            assertEquals(Ore.SILVER,FieldSurvey.read(other).target());
            assertEquals(land,FieldSurvey.read(other).anchor());
        }
    }

    @Test void contrastOnlyBetweenNearbyIndependentMetalObservations() {
        var plain=Component.literal("ordinary");
        for(var clue:List.of(BED_SILVER,PAN_SILVER)) {
            var silver=new Sample(clue,0,0);
            for(int dx:new int[]{0,7,193,Integer.MIN_VALUE,Integer.MAX_VALUE})
                assertSame(plain,RiverSamples.compareBed(silver,new Sample(PAN_GOLD,dx,0),plain));
            for(int dx:new int[]{-8,192}) {
                var gold=new Sample(PAN_GOLD,dx,0);
                assertEquals(text("earlier"),RiverSamples.compareBed(silver,gold,plain));
                if(clue==BED_SILVER) assertEquals(text("later"),RiverSamples.compareBed(gold,silver,plain));
                assertSame(plain,RiverSamples.contrast(silver,gold,plain));
                assertSame(plain,RiverSamples.contrast(gold,silver,plain));
            }
            for(var other:List.of(PAN_TIN,PAN_PLATINUM,FLAKY,COPPER,FLECKS))
                assertSame(plain,RiverSamples.compareBed(silver,new Sample(other,10,0),plain));
        }
    }

    @Test void playerCanDiscoverTheComparison() throws Exception {
        var lang=JsonParser.parseString(Files.readString(Path.of("src/main/resources/assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        for(String key:List.of("face","brush","gold","silver","paler","yellow","other","earlier","later","refined","recovered"))
            assertTrue(lang.has(KEY+key),key);
        assertTrue(lang.get("tooltip.realistic_worldgen.compare_fleck").getAsString().contains("brushed"));
        assertTrue(lang.has(FieldSurvey.KEY+"kind.bed_silver"));
        assertFalse(lang.get("guide.realistic_worldgen.field.silver").getAsString().contains("gold flake"));
        assertTrue(lang.get("guide.realistic_worldgen.field.silver.linked").getAsString().contains("gold flake"));
    }
}
