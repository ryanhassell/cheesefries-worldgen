package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposits.Ore;

import static org.junit.jupiter.api.Assertions.*;

class OutcropCheckTests {
    @BeforeAll static void setup() {
        ProspectorTests.setup();
        for(var item:List.of(Items.RAW_COPPER,Items.COPPER_NUGGET,Items.RAW_IRON,Items.IRON_NUGGET,
                Items.BRICK,Items.FLINT,Items.QUARTZ,Items.RAW_GOLD)) {
            var h=item.builtInRegistryHolder();
            if(!h.areComponentsBound()) h.bindComponents(DataComponents.COMMON_ITEM_COMPONENTS);
        }
    }

    @Test void onlyTheTwoBoulderMetalsArmAComparison() {
        for(var item:List.of(Items.RAW_IRON,Items.IRON_NUGGET)) assertSame(Ore.IRON,OutcropCheck.reference(new ItemStack(item)));
        for(var item:List.of(Items.RAW_COPPER,Items.COPPER_NUGGET)) assertSame(Ore.COPPER,OutcropCheck.reference(new ItemStack(item)));
        var rock=Blocks.IRON_ORE.defaultBlockState();
        for(var item:List.of(Items.BRICK,Items.COMPASS,Items.FILLED_MAP,Items.FLINT,Items.QUARTZ,Items.RAW_GOLD))
            assertFalse(OutcropCheck.equipped(InteractionHand.MAIN_HAND,false,false,new ItemStack(item),rock));
        var raw=new ItemStack(Items.RAW_IRON);
        assertFalse(OutcropCheck.equipped(InteractionHand.MAIN_HAND,true,false,raw,rock));
        assertFalse(OutcropCheck.equipped(InteractionHand.MAIN_HAND,false,true,raw,rock));
        assertFalse(OutcropCheck.equipped(InteractionHand.OFF_HAND,false,false,raw,rock));
    }

    @Test void creativeAndOtherDimensionsCannotConsumeAComparison() {
        assertFalse(OutcropCheck.silent(false,Level.OVERWORLD));
        assertTrue(OutcropCheck.silent(true,Level.OVERWORLD));
        assertTrue(OutcropCheck.silent(false,Level.NETHER));
        assertTrue(OutcropCheck.silent(false,Level.END));
        assertNull(OutcropCheck.reference(ItemStack.EMPTY));
        assertNull(OutcropCheck.reference(new ItemStack(Items.COPPER_NUGGET,0)));
    }

    @Test void aPlacedSpecimenNeverConsultsTheLodeAndMissingDataIsNotNegativeEvidence() {
        var rock=Component.literal("Diorite");
        var attempts=new AtomicInteger();
        var placed=OutcropCheck.compare(true,Ore.COPPER,rock,()->fail("placed face checked for geology"));
        assertEquals(Component.translatable(OutcropCheck.KEY+"placed"),placed);
        assertEquals(FieldSurvey.text("unready"),OutcropCheck.compare(false,Ore.COPPER,rock,()->null));
        for(boolean fits:new boolean[]{false,true}) {
            var line=OutcropCheck.compare(false,Ore.COPPER,rock,()->{attempts.incrementAndGet();return fits;});
            assertEquals(Component.translatable(OutcropCheck.KEY+(fits?"fits":"loose"),
                    ProspectingMap.mineral(Ore.COPPER),rock),line);
        }
        assertEquals(2,attempts.get());
    }

    @Test void bothOffhandReferencesCanActuallyDropFromLooseFloat() throws Exception {
        var root=Path.of("src/main/resources");
        var lang=JsonParser.parseString(Files.readString(root.resolve("assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        for(var key:List.of("float","placed","different","fits","loose")) assertTrue(lang.has(OutcropCheck.KEY+key));
        assertTrue(lang.get(OutcropCheck.KEY+"float").getAsString().contains("offhand"));
        for(String metal:List.of("iron","copper")) {
            var table=root.resolve("data/realistic_worldgen/loot_table/blocks/ore_float_"+metal+".json");
            var pools=JsonParser.parseString(Files.readString(table)).getAsJsonObject().getAsJsonArray("pools");
            assertFalse(pools.isEmpty());
            for(var pool:pools) {
                var entries=pool.getAsJsonObject().getAsJsonArray("entries").asList();
                for(String item:List.of("raw_"+metal,metal+"_nugget"))
                    assertTrue(entries.stream().map(e->e.getAsJsonObject()).anyMatch(e->
                            ("minecraft:"+item).equals(e.get("name").getAsString())&&e.get("weight").getAsInt()>0));
            }
        }
    }
}
