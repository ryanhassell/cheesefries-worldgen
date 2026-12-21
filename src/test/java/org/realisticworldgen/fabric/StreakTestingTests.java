package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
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
}
