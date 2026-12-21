package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits.Ore;
import org.realisticworldgen.planet.Deposits.Part;
import org.realisticworldgen.planet.Deposits.Type;
import org.realisticworldgen.planet.Geology.Province;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.PegmatiteStudy.*;

class PegmatiteStudyTests {
    @BeforeAll static void setup() {
        StreakTestingTests.setup();
        var gem=Items.EMERALD.builtInRegistryHolder();
        if(!gem.areComponentsBound()) gem.bindComponents(DataComponents.COMMON_ITEM_COMPONENTS);
    }
    static final Deposit BODY=new Deposit(Type.PEGMATITE_EMERALD,17,8,8,77,32,46,3.5,.5,0,0,.18,.16,false,false,null);
    static BlockPos sheet() {
        for(int x=0;x<16;x++) for(int z=0;z<16;z++)
            if(BODY.part(x,78,z)==Part.GANGUE) return new BlockPos(x,78,z);
        throw new AssertionError("missing fixture sheet");
    }
    static Site rock() {return new Site(Blocks.GRANITE.defaultBlockState(),Province.METAMORPHIC);}
    static ItemStack brick() {return StreakTesting.rub(new ItemStack(Items.BRICK),Ore.EMERALD).replacement();}

    @Test void onlyTwoGraniteCellsOfTheDikeMayReachALedge() {
        int yes=0,no=0;
        for(int x=0;x<16;x++) for(int z=0;z<16;z++) for(int y=74;y<=80;y++) {
            var lower=BODY.part(x,y,z);
            var tip=CliffLodes.continuation(BODY,x,y,z,lower);
            if(lower==Part.GANGUE&&BODY.part(x,y+1,z)==Part.GANGUE) {
                assertEquals(Part.GANGUE,tip);yes++;
            } else {assertEquals(Part.NONE,tip);no++;}
        }
        assertTrue(yes>0&&no>0);
        assertFalse(CliffLodes.lode(BODY.type));
    }

    @Test void aRealSheetCanBeFollowedEvenWithoutFindingAnEmerald() {
        var b=brick();var p=sheet();
        assertTrue(eligible(b,rock().rock()));
        assertFalse(eligible(new ItemStack(Items.EMERALD),rock().rock()));
        assertFalse(eligible(new ItemStack(Items.BRICK),rock().rock()));
        assertFalse(eligible(StreakTesting.rub(new ItemStack(Items.BRICK),Ore.JADE).replacement(),rock().rock()));
        assertEquals(line("sheet"),compare(b,p,rock(),List.of(BODY),v->fail(),()->fail()));
        assertEquals(p,mark(b));
        assertFalse(granite(BODY,p,new Site(rock().rock(),Province.CARBONATE)));
        assertFalse(granite(BODY,p,new Site(Blocks.STONE.defaultBlockState(),rock().province())));
        assertFalse(granite(BODY,p.above(20),rock()));
        var before=b.copy();
        assertEquals(line("ordinary"),compare(b,p.above(20),rock(),List.of(BODY),v->fail(),()->fail()));
        assertTrue(ItemStack.matches(before,b));
        var stack=b.copyWithCount(2);
        assertEquals(line("split"),compare(stack,p,rock(),List.of(BODY),v->fail(),()->fail()));
        assertEquals(p,mark(stack));
    }

    @Test void cleaningRemovesOnlyTheStudyAndTheOriginalMark() {
        var b=brick();
        b.set(DataComponents.CUSTOM_NAME,Component.literal("Outcrop"));
        CustomData.update(DataComponents.CUSTOM_DATA,b,t->t.putInt("other",17));
        compare(b,sheet(),rock(),List.of(BODY),v->fail(),()->fail());
        var plain=StreakTesting.clean(b).replacement();
        assertNull(mark(plain));
        assertNull(StreakTesting.sample(plain));
        assertEquals(17,plain.get(DataComponents.CUSTOM_DATA).copyTag().getIntOr("other",0));
        assertEquals("Outcrop",plain.getHoverName().getString());
        assertEquals(ProspectorGuide.Entry.EMERALD,StreakTesting.sample(b));
    }

    @Test void rangeIsLocalInThreeDimensionsAndCannotOverflow() {
        assertTrue(local(BlockPos.ZERO,new BlockPos(0,-32,0)));
        assertFalse(local(BlockPos.ZERO,new BlockPos(1,-32,0)));
        assertFalse(local(new BlockPos(Integer.MIN_VALUE,0,0),new BlockPos(Integer.MAX_VALUE,0,0)));
        assertFalse(local(null,BlockPos.ZERO));
    }

    @Test void existingGuideTeachesTheMethodAndThePageNeedsAnObservation() throws Exception {
        var root=Path.of("src/main/resources");
        var lang=JsonParser.parseString(Files.readString(root.resolve("assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        assertTrue(lang.get("guide.realistic_worldgen.field.emerald").getAsString().contains("brick"));
        assertTrue(lang.get("guide.realistic_worldgen.match.emerald").getAsString().contains("pegmatite"));
        for(var key:List.of("use","next","unready","unconfirmed","split","start","sheet","ordinary","continues","verified"))
            assertTrue(lang.has(KEY+key),key);
        var page=JsonParser.parseString(Files.readString(root.resolve(
                "data/realistic_worldgen/advancement/prospecting/pegmatite.json"))).getAsJsonObject();
        assertEquals("minecraft:impossible",page.getAsJsonObject("criteria")
                .getAsJsonObject(HandLensItem.OBSERVED).get("trigger").getAsString());
        assertFalse(page.has("rewards"));
        assertFalse(page.getAsJsonObject("display").get("announce_to_chat").getAsBoolean());
    }
}
