package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.FieldSurvey.Clue;
import org.realisticworldgen.fabric.FieldSurvey.Sample;
import org.realisticworldgen.planet.Deposits.Ore;
import org.realisticworldgen.planet.PanYield;
import org.realisticworldgen.planet.PlacerTier;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.FieldSurvey.Clue.*;

class FieldSurveyTests {
    @BeforeAll static void bootstrap() {ProspectorTests.setup();}
    // Vanilla carrier for the component tests. The registered lens is exercised in the registry probe.
    static ItemStack blank() {return new ItemStack(Items.COMPASS);}
    static void log(ItemStack lens,Clue c,int x) {FieldSurvey.record(lens,new Sample(c,x,0));}

    @Test void independentEvidenceNarrowsSevenMetals() {
        for(var row:List.of(List.of(PAN_GOLD,FLAKY),List.of(PAN_SILVER,WIRY),List.of(PAN_TIN,PRISMATIC),
                List.of(IRON,BANDED),List.of(COPPER,FLOWER),List.of(LEAD,VIOLET),List.of(ZINC,VIOLET),
                List.of(STAIN,FLOWER),List.of(GOLD,FLECKS),List.of(SILVER,CALCITE),List.of(TIN,GREISEN))) {
            var lens=blank();
            log(lens,row.getFirst(),-80);
            assertNull(FieldSurvey.read(lens).target());
            log(lens,row.getLast(),0);
            assertEquals(row.getFirst().ore,FieldSurvey.read(lens).target());
        }
        for(var b:List.of(CUBIC,SPONGY)) {
            var lens=blank();
            log(lens,VIOLET,1);
            assertNull(FieldSurvey.read(lens).target());
            log(lens,b,2);
            assertEquals(b.ore,FieldSurvey.read(lens).target());
        }
    }

    @Test void unrelatedOrRepeatedObservationsNeverOverwriteTheLead() {
        var lens=blank();
        log(lens,CALCITE,1);
        assertNull(FieldSurvey.read(lens));
        log(lens,SILVER,0);
        var first=FieldSurvey.read(lens);
        log(lens,WIRY,0);
        log(lens,WIRY,81);
        log(lens,SILVER,14);
        log(lens,PAN_GOLD,10);
        log(lens,PRISMATIC,10);
        assertEquals(first,FieldSurvey.read(lens));
        log(lens,WIRY,80);
        var second=FieldSurvey.read(lens);
        assertEquals(Ore.SILVER,second.target());
        log(lens,TIN,3);
        assertEquals(second,FieldSurvey.read(lens));
        assertFalse(new Sample(IRON,Integer.MIN_VALUE,0).within(Integer.MAX_VALUE,0,80));
    }

    @Test void followTheBedThenNarrowOntoTheBank() {
        var lens=blank();
        log(lens,PAN_TIN,0);
        log(lens,PAN_TIN,7);
        FieldSurvey.record(lens,new Sample(PAN_TIN,5,5));
        log(lens,PAN_TIN,193);
        assertNull(FieldSurvey.read(lens).target());
        log(lens,PAN_TIN,8);
        var pair=FieldSurvey.read(lens);
        assertTrue(pair.river());
        assertTrue(pair.local(new BlockPos(104,50,0)));
        assertFalse(pair.local(new BlockPos(105,50,0)));
        log(lens,CALCITE,20);
        assertEquals(pair,FieldSurvey.read(lens));
        log(lens,GREISEN,200);
        var bank=FieldSurvey.read(lens);
        assertFalse(bank.river());
        assertEquals(Ore.TIN,bank.target());
        assertEquals(pair.second(),bank.first());
        assertTrue(bank.local(new BlockPos(248,-32,0)));
        assertFalse(bank.local(new BlockPos(249,65,0)));
        FieldSurvey.clear(lens);
        log(lens,TIN,-192);
        log(lens,PAN_TIN,0);
        assertTrue(FieldSurvey.read(lens).local(new BlockPos(-192,42,0)));
        assertFalse(FieldSurvey.read(lens).local(BlockPos.ZERO));
    }

    @Test void logOnlySupportedReadingsAndRealPayouts() {
        var hit=new PanYield.Pan(.3,PanYield.Colour.RICH,false,PlacerTier.LEAN);
        var empty=new PanYield.Pan(0,PanYield.Colour.NONE,false,null);
        var spent=new PanYield.Pan(.03,PanYield.Colour.TRACE,true,PlacerTier.LEAN);
        assertEquals(PAN_SILVER,FieldSurvey.panClue(hit,true,true,false));
        assertEquals(PAN_GOLD,FieldSurvey.panClue(hit,false,true,false));
        assertEquals(PAN_TIN,FieldSurvey.panClue(empty,false,false,true));
        assertNull(FieldSurvey.panClue(spent,true,true,false));
        assertNull(FieldSurvey.panClue(hit,true,false,false));
        assertNull(FieldSurvey.panClue(empty,false,false,false));
        assertNull(FieldSurvey.panClue(empty,true,true,false));
        assertNull(FieldSurvey.panClue(new PanYield.Pan(0,PanYield.Colour.NONE,true,null),false,false,true));
    }

    @Test void legacyAndMalformedStacksAndRoundTrip() {
        var lens=blank();
        assertNull(FieldSurvey.read(lens));
        CustomData.update(DataComponents.CUSTOM_DATA,lens,t->t.putInt("other",37));
        log(lens,PAN_SILVER,-190);
        log(lens,WIRY,2);
        var ops=RegistryOps.create(NbtOps.INSTANCE,RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY));
        var saved=ItemStack.CODEC.encodeStart(ops,lens).getOrThrow();
        var copy=ItemStack.CODEC.parse(ops,saved).getOrThrow();
        assertEquals(FieldSurvey.read(lens),FieldSurvey.read(copy));
        FieldSurvey.clear(copy);
        assertNull(FieldSurvey.read(copy));
        assertEquals(37,copy.get(DataComponents.CUSTOM_DATA).copyTag().getIntOr("other",0));
        assertNotNull(FieldSurvey.read(lens));
        var bad=new CompoundTag();
        bad.put("first",new Sample(TIN,2,3).save());
        bad.putString("second","unknown");
        CustomData.update(DataComponents.CUSTOM_DATA,lens,t->t.put(FieldSurvey.TAG,bad));
        assertNull(FieldSurvey.read(lens));
        log(lens,GOLD,30);
        assertEquals(GOLD,FieldSurvey.read(lens).first().clue());
    }

    @Test void checkOnlyACloseMatchingSpecimenKeepNotesOnFailure() {
        var lens=blank();
        Supplier<Boolean> forbidden=()->{throw new AssertionError("unexpected lookup");};
        log(lens,COPPER,10);
        FieldSurvey.finish(lens,BlockPos.ZERO,Ore.COPPER,forbidden,forbidden);
        log(lens,STAIN,20);
        var before=FieldSurvey.read(lens);
        FieldSurvey.finish(lens,BlockPos.ZERO,Ore.IRON,forbidden,forbidden);
        FieldSurvey.finish(lens,new BlockPos(69,100,0),Ore.COPPER,forbidden,forbidden);
        FieldSurvey.finish(lens,BlockPos.ZERO,Ore.COPPER,()->null,forbidden);
        FieldSurvey.finish(lens,BlockPos.ZERO,Ore.COPPER,()->false,forbidden);
        FieldSurvey.finish(lens,BlockPos.ZERO,Ore.COPPER,()->true,()->null);
        assertEquals(before,FieldSurvey.read(lens));
        assertTrue(FieldSurvey.finish(lens,BlockPos.ZERO,Ore.COPPER,()->true,()->true).toString().contains(".verified"));
        assertNull(FieldSurvey.read(lens));
        FieldSurvey.finish(lens,BlockPos.ZERO,Ore.COPPER,forbidden,forbidden);
    }

    @Test void rewardsAreQuietAndNeverGrantedForPickingUpLoot() throws IOException {
        var root=Path.of("src/main/resources");
        var lang=JsonParser.parseString(Files.readString(root.resolve("assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        for(var ore:List.of(Ore.IRON,Ore.COPPER,Ore.GOLD,Ore.SILVER,Ore.TIN,Ore.LEAD,Ore.ZINC,
                Ore.RUBY,Ore.SAPPHIRE,Ore.PLATINUM,Ore.JADE)) {
            var file=root.resolve("data/realistic_worldgen/advancement/prospecting/survey_"+ore.id()+".json");
            var page=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            assertEquals("realistic_worldgen:prospecting/lens",page.get("parent").getAsString());
            var criteria=page.getAsJsonObject("criteria");
            assertEquals(1,criteria.size());
            assertEquals("minecraft:impossible",criteria.getAsJsonObject("verified").get("trigger").getAsString());
            assertEquals(25,page.getAsJsonObject("rewards").get("experience").getAsInt());
            var display=page.getAsJsonObject("display");
            assertFalse(display.get("show_toast").getAsBoolean()||display.get("announce_to_chat").getAsBoolean());
            for(var key:List.of("title","description")) assertTrue(lang.has(display.getAsJsonObject(key).get("translate").getAsString()));
            for(var key:List.of("start.","seek.")) assertTrue(lang.has(FieldSurvey.KEY+key+ore.id()));
        }
    }
}
