package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.FieldSurvey.Clue;
import org.realisticworldgen.planet.Deposits.Ore;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.StreakTesting.*;

class StreakTestingTests {
    @BeforeAll static void setup() {
        ProspectorGuideTests.setup();
        var holder=Items.BRICK.builtInRegistryHolder();
        if(!holder.areComponentsBound()) holder.bindComponents(DataComponents.COMMON_ITEM_COMPONENTS);
    }
    static ItemStack brick() {return new ItemStack(Items.BRICK);}

    @Test void onlyCollectableFloatCanUpdateTheGuide() {
        int count=0;
        for(var ore:Ore.values()) {
            var plain=brick();
            var result=rub(plain,ore);
            assertTrue(ItemStack.matches(plain,brick()));
            if(!HillsideFloat.carries(ore)||ore==Ore.URANIUM) {
                assertTrue(result.replacement().isEmpty());
                continue;
            }
            var marked=result.replacement();
            assertEquals(1,marked.getCount());
            assertTrue(marked.is(Items.BRICK));
            var loaded=ProspectorGuideTests.reload(marked);
            assertEquals(ore,ProspectorGuide.sample(loaded).ore);
            assertTrue(ItemStack.matches(plain,clean(loaded).replacement()));
            count++;
        }
        assertEquals(14,count);
    }

    @Test void comparisonKeepsTheFirstMarkUntilItIsCleaned() {
        var first=rub(brick(),Ore.RUBY).replacement();
        var before=first.copy();
        var match=rub(first,Ore.RUBY);
        assertTrue(match.line().toString().contains(KEY+"same"));
        var other=rub(first,Ore.GARNET);
        assertTrue(other.line().toString().contains(KEY+"compare"));
        assertTrue(other.line().toString().contains("read.garnet"));
        assertTrue(other.line().toString().contains("prospector.ruby"));
        assertTrue(match.replacement().isEmpty()&&other.replacement().isEmpty());
        assertTrue(rub(first,Ore.URANIUM).replacement().isEmpty());
        assertTrue(ItemStack.matches(before,first));
        var clean=clean(first).replacement();
        assertNull(sample(clean));
        assertEquals(Ore.GARNET,sample(rub(clean,Ore.GARNET).replacement()).ore);
    }

    @Test void stackedNamedOrForeignBricksAreNeverRewritten() {
        var named=brick();
        named.set(DataComponents.CUSTOM_NAME,Component.literal("Kiln project"));
        var other=brick();
        CustomData.update(DataComponents.CUSTOM_DATA,other,t->t.putString(TAG,"diamond"));
        for(var stack:List.of(named,other,brick().copyWithCount(64))) {
            var before=stack.copy();
            assertNull(ProspectorGuide.sample(stack));
            assertTrue(rub(stack,Ore.LEAD).replacement().isEmpty());
            assertTrue(clean(stack).replacement().isEmpty());
            assertTrue(ItemStack.matches(before,stack));
        }
        var stack=rub(brick(),Ore.SILVER).replacement().copyWithCount(2);
        assertTrue(clean(stack).replacement().isEmpty());
        assertTrue(rub(stack,Ore.GOLD).replacement().isEmpty());
        assertEquals(2,stack.getCount());
    }

    @Test void cleaningAHandedDownMarkPreservesOtherComponents() {
        var marked=rub(brick(),Ore.LEAD).replacement();
        marked.set(DataComponents.CUSTOM_NAME,Component.literal("North camp"));
        CustomData.update(DataComponents.CUSTOM_DATA,marked,t->t.putInt("mine",9));
        var copy=ProspectorGuideTests.reload(marked);
        var plain=clean(copy).replacement();
        assertNull(sample(plain));
        assertEquals("North camp",plain.get(DataComponents.CUSTOM_NAME).getString());
        assertEquals(9,plain.get(DataComponents.CUSTOM_DATA).copyTag().getIntOr("mine",0));
        assertEquals(Ore.LEAD,sample(copy).ore);
    }

    @Test void anExistingBookCanCrossReferenceAFieldRubbingWithoutLosingItsPages() {
        var notes=ProspectorGuideTests.add(ProspectorGuide.Entry.GOLD,ProspectorGuideTests.plain());
        var before=notes.copy();
        var chip=rub(brick(),Ore.SILVER).replacement();
        var silver=ProspectorGuide.examine(ProspectorGuide.sample(chip),null,notes).replacement();
        assertEquals(2,ProspectorGuide.read(silver).samples().size());
        assertTrue(ItemStack.matches(before,notes));
        assertTrue(ProspectorGuide.examine(sample(chip),null,silver).replacement().isEmpty());
        var finished=ProspectorGuide.examine(null,ProspectorGuideTests.CALCITE,silver).replacement();
        assertEquals(1,ProspectorGuide.read(ProspectorGuideTests.reload(finished)).pairs());
        assertEquals(Ore.SILVER,sample(chip).ore);
    }

    @Test void readingsAndCleanupAreDiscoverable() throws IOException {
        var file=Path.of("src/main/resources/assets/realistic_worldgen/lang/en_us.json");
        var lang=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        for(var key:List.of("use","title","single","same","compare","saved","clean","study","split","cleared",
                "plain","oxide","jaspilite","uranium")) assertTrue(lang.has(KEY+key),key);
        for(var ore:Ore.values()) if(entry(ore)!=null) assertTrue(lang.has(KEY+"read."+ore.id()));
        assertTrue(lang.get(KEY+"jaspilite").getAsString().contains("Red streak"));
        assertTrue(lang.get("advancements.realistic_worldgen.prospecting.float.description").getAsString().contains("brick"));
    }

    @Test void fieldReferenceSurvivesHandoffAndNeverCompletesASurvey() {
        var ordinary=Component.literal("ordinary");
        for(var clue:List.of(Clue.WIRY,Clue.FLAKY,Clue.BANDED,Clue.PRISMATIC,Clue.CUBIC,Clue.SPONGY,Clue.STAIN)) {
            var mark=ProspectorGuideTests.reload(rub(brick(),clue.ore).replacement());
            var before=mark.copy();
            var expected=text("fits",ProspectingMap.mineral(clue.ore),entry(clue.ore).hint());
            assertEquals(expected,compare(mark,clue,ordinary));
            assertEquals(expected,compare(mark,clue,ordinary));
            assertTrue(ItemStack.matches(before,mark));
            assertNull(FieldSurvey.read(mark));
            assertSame(ordinary,compare(mark,null,ordinary)); // plain oxide
            assertSame(ordinary,compare(mark.copyWithCount(2),clue,ordinary));
            assertSame(ordinary,compare(clean(mark).replacement(),clue,ordinary));
        }
        var lens=ProspectorGuideTests.plain();
        var lead=rub(brick(),Ore.LEAD).replacement();
        FieldSurvey.record(lens,new FieldSurvey.Sample(Clue.LEAD,1,1));
        var pending=lens.copy();
        assertEquals(text("wild.lead"),compare(lead,Clue.VIOLET,ordinary));
        FieldSurvey.finish(lens,net.minecraft.core.BlockPos.ZERO,Ore.LEAD,lead,()->fail("verify"),()->fail("grant"));
        assertTrue(ItemStack.matches(pending,lens));
    }

    @Test void companionPatternsSuggestAnotherMetalButRemainSeparateSurveyTargets() {
        record Pair(Ore ore,Clue companion,String key) {}
        for(var pair:List.of(new Pair(Ore.GOLD,Clue.WIRY,"vein"),new Pair(Ore.SILVER,Clue.FLAKY,"vein"),
                new Pair(Ore.LEAD,Clue.SPONGY,"pod"),new Pair(Ore.ZINC,Clue.CUBIC,"pod"),
                new Pair(Ore.TIN,Clue.BANDED,"unlike"))) {
            var mark=rub(brick(),pair.ore).replacement();
            assertEquals(text(pair.key,ProspectingMap.mineral(pair.companion.ore),ProspectingMap.mineral(pair.ore)),
                    compare(mark,pair.companion,Component.empty()));
            var loose=Clue.parse(pair.ore.id());
            assertEquals("different",FieldSurvey.conflict(new FieldSurvey.Sample(loose,1,1),
                    new FieldSurvey.Sample(pair.companion,3,3)));
        }
    }

    @Test void onlyRelevantBricksAndVisibleSignsChangeTheReading() throws IOException {
        var file=Path.of("src/main/resources/assets/realistic_worldgen/lang/en_us.json");
        var lang=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        var ordinary=Component.literal("ordinary");
        var invalid=brick();
        CustomData.update(DataComponents.CUSTOM_DATA,invalid,t->t.putString(TAG,"uranium"));
        for(var stack:List.of(ItemStack.EMPTY,brick(),invalid,ProspectorGuideTests.plain()))
            for(var clue:Clue.values()) assertSame(ordinary,compare(stack,clue,ordinary));
        int tips=0,wild=0;
        for(var ore:Ore.values()) {
            var mark=rub(brick(),ore).replacement();
            if(mark.isEmpty()) continue;
            var lines=new ArrayList<Component>(List.of(Component.empty()));
            tooltip(mark,lines);
            var tip=switch(ore) {
                case LEAD,ZINC -> "violet";
                case JADE,PLATINUM -> "alyssum";
                case GOLD,SILVER,IRON,TIN -> "rust";
                case COPPER -> "copper";
                default -> null;
            };
            if(tip!=null) {
                String key="surface."+tip;
                assertTrue(lines.stream().anyMatch(c->c.getContents().equals(text(key).getContents())));
                assertTrue(lang.get(KEY+key).getAsString().contains("lens"));
                tips++;
            } else assertFalse(lines.toString().contains(KEY+"surface."));
            for(var clue:Clue.values()) {
                var line=compare(mark,clue,ordinary);
                if(clue.kind==FieldSurvey.Kind.FLOWER&&clue.supports(ore)) {
                    var key="wild."+ore.id();
                    assertEquals(text(key),line);
                    assertTrue(lang.get(KEY+key).getAsString().contains("If wild"));
                    wild++;
                } else if(!(clue.kind==FieldSurvey.Kind.RUST&&OxideRockBlock.Boxwork.of(ore)!=OxideRockBlock.Boxwork.PLAIN)
                        &&!(clue==Clue.STAIN&&ore==Ore.COPPER)) assertSame(ordinary,line,ore+" / "+clue);
            }
        }
        assertEquals(9,tips);
        assertEquals(5,wild);
        for(var key:List.of("fits","vein","pod","unlike")) {
            String line=lang.get(KEY+key).getAsString();
            assertTrue(line.contains("%1$s")&&line.contains("%2$s"));
        }
    }
}
