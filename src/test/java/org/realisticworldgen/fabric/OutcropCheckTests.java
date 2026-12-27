package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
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

    @Test void aFreshReaderCannotUseTheLensToSortUntestedGrains() {
        for(var metal:List.of(Items.IRON_NUGGET,Items.COPPER_NUGGET,Items.GOLD_NUGGET)) {
            var holder=metal.builtInRegistryHolder();
            if(!holder.areComponentsBound()) holder.bindComponents(DataComponents.COMMON_ITEM_COMPONENTS);
            var grain=new ItemStack(metal);
            // A missing personal attachment is the empty set on either side.
            assertTrue(HandLensItem.observationOnly(null,false,grain));
            assertFalse(HandLensItem.observationOnly(null,true,grain));
        }
        for(var visible:List.of(Items.RAW_COPPER,Items.RAW_IRON,Items.BRICK,Items.COMPASS))
            assertFalse(HandLensItem.observationOnly(null,false,new ItemStack(visible)));
        assertFalse(HandLensItem.observationOnly(null,false,ItemStack.EMPTY));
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

    @Test void exposedEdgeGivesOneStepFromTheClickedHostOnAllSixSides() {
        var host=new BlockPos(15,70,-16);
        for(var side:Direction.values()) {
            var ore=host.relative(side);
            var eye=Vec3.atCenterOf(host).add(side.getAxis()==Direction.Axis.Y?new Vec3(0,0,-3):new Vec3(0,3,0));
            var look=Vec3.atCenterOf(host).subtract(eye).normalize();
            var reads=new AtomicInteger();
            Function<BlockPos,BlockState> loaded=p->{
                reads.incrementAndGet();
                return (p.equals(ore)?Blocks.IRON_ORE:p.equals(host)?Blocks.STONE:Blocks.AIR).defaultBlockState();
            };
            var key=switch(side) {
                case UP -> OutcropCheck.KEY+"above";
                case DOWN -> OutcropCheck.KEY+"below";
                default -> SalmonReading.KEY+side.getName();
            };
            assertEquals(Component.translatable(OutcropCheck.KEY+"edge",ProspectingMap.mineral(Ore.IRON),
                    Blocks.STONE.getName(),Component.translatable(key)),OutcropCheck.edge(host,Blocks.STONE,Ore.IRON,
                    Blocks.IRON_ORE,eye,look,4.5,loaded,p->{assertEquals(ore,p);return false;}));
            assertTrue(reads.get()<=12);
            assertEquals(Component.translatable(OutcropCheck.KEY+"placed"),OutcropCheck.edge(host,Blocks.STONE,Ore.IRON,
                    Blocks.IRON_ORE,eye,look,4.5,loaded,p->true));
        }
    }

    @Test void coveredAndUnloadedEdgesAreSilentUntilTheViewActuallyOpens() {
        var host=new BlockPos(15,70,0);
        var ore=host.east();
        var eye=Vec3.atCenterOf(host).add(0,0,-3);
        var look=new Vec3(0,0,1);
        for(var mask:new BlockState[]{Blocks.STONE.defaultBlockState(),Blocks.OAK_LEAVES.defaultBlockState(),null}) {
            Function<BlockPos,BlockState> loaded=p->p.equals(ore.north())?mask:
                    (p.equals(ore)?Blocks.COPPER_ORE:Blocks.AIR).defaultBlockState();
            assertNull(OutcropCheck.edge(host,Blocks.STONE,Ore.COPPER,Blocks.COPPER_ORE,eye,look,4.5,
                    loaded,p->fail("placement read through cover")));
        }
        for(var block:new BlockState[]{null,Blocks.AIR.defaultBlockState(),Blocks.IRON_ORE.defaultBlockState(),
                Blocks.DEEPSLATE_COPPER_ORE.defaultBlockState()})
            assertNull(OutcropCheck.edge(host,Blocks.STONE,Ore.COPPER,Blocks.COPPER_ORE,eye,look,4.5,
                    p->p.equals(ore)?block:Blocks.AIR.defaultBlockState(),p->fail("absent or wrong pair")));
        Function<BlockPos,BlockState> open=p->(p.equals(ore)?Blocks.COPPER_ORE:Blocks.AIR).defaultBlockState();
        assertNull(OutcropCheck.edge(host,Blocks.STONE,Ore.COPPER,Blocks.COPPER_ORE,eye,look,3,
                open,p->fail("outside reach")));
        assertNull(OutcropCheck.edge(host,Blocks.STONE,Ore.COPPER,Blocks.COPPER_ORE,eye,look.scale(-1),4.5,
                open,p->fail("behind the player")));
        assertNotNull(OutcropCheck.edge(host,Blocks.STONE,Ore.COPPER,Blocks.COPPER_ORE,eye,look,4.5,open,p->false));
    }

    @Test void bothOffhandReferencesCanActuallyDropFromLooseFloat() throws Exception {
        var root=Path.of("src/main/resources");
        var lang=JsonParser.parseString(Files.readString(root.resolve("assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        for(var key:List.of("float","placed","different","fits","loose","edge","above","below")) assertTrue(lang.has(OutcropCheck.KEY+key));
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
