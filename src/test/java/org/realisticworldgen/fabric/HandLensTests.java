package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.OxideRockBlock.Boxwork;
import org.realisticworldgen.planet.Deposits.Ore;
import org.realisticworldgen.planet.PanStock;
import org.realisticworldgen.planet.PanYield;
import org.realisticworldgen.planet.PlacerGold;
import org.realisticworldgen.planet.PlacerHost;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class HandLensTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void onlyTheSixRustSourcesGiveADiagnosticPattern() {
        var expected=Map.of(Ore.LEAD,Boxwork.CUBIC,Ore.ZINC,Boxwork.SPONGY,Ore.IRON,Boxwork.BANDED,
                Ore.TIN,Boxwork.PRISMATIC,Ore.GOLD,Boxwork.FLAKY,Ore.SILVER,Boxwork.WIRY);
        for(var ore:Ore.values()) assertSame(expected.getOrDefault(ore,Boxwork.PLAIN),Boxwork.of(ore));
        assertEquals(7,Boxwork.values().length);
        assertEquals("plain",Boxwork.values()[0].getSerializedName());
    }

    @Test void obstructedOrMissedTargetsDoNotGiveAReading() {
        var pos=new BlockPos(2,70,6);
        var at=Vec3.atCenterOf(pos);
        assertTrue(HandLensItem.sees(pos,new BlockHitResult(at,Direction.UP,pos,false)));
        assertFalse(HandLensItem.sees(pos,new BlockHitResult(at,Direction.UP,pos.above(),false)));
        assertFalse(HandLensItem.sees(pos,BlockHitResult.miss(at,Direction.UP,pos)));
    }

    @Test void gemStudiesRejectAnIdenticalReplacementAndRequireTheSameLoadedFace() {
        for(var ore:Set.of(Blocks.DIAMOND_ORE,Blocks.EMERALD_ORE)) {
            var face=ore.defaultBlockState();
            assertFalse(HandLensItem.studyRefusal(face,face,false));
            assertTrue(HandLensItem.studyRefusal(face,face,true));
            assertTrue(HandLensItem.studyRefusal(face,null,false));
            assertTrue(HandLensItem.studyRefusal(face,Blocks.AIR.defaultBlockState(),true));
        }
    }

    @Test void failedPanCanShowTheGrainWithoutASecondDraw() {
        for(var example:Map.of(6,"coarse",7,"fine",24,"fine",25,"flour").entrySet()) {
            var input=new ProspectingPanTests.Bar() {
                @Override public int reach(int cell) {return example.getKey();}
            };
            var reading=GoldPanning.reading(input,0,80,0);
            var stock=new PanStock();
            var pan=GoldPanning.plain(stock,reading,PlacerHost.COARSE,0,0,200,.999,.5);
            assertFalse(pan.find());
            assertNotEquals(PanYield.Colour.NONE,pan.colour());
            var sample=FieldSurvey.gold(BlockPos.ZERO,pan,reading,net.minecraft.world.item.ItemStack.EMPTY,false);
            assertEquals(example.getValue(),sample.grain().name().toLowerCase(java.util.Locale.ROOT));
            assertTrue(GoldPanning.fieldLine(pan,reading).toString().contains("gold_pan.trap.bar"));
            assertNotEquals(LensCue.Tier.NEUTRAL,GoldPanning.residue(pan,reading));
            assertEquals(.85,stock.stock(1,0,200),1e-6);
        }
    }

    @Test void noFindingsInventedOnDeadWorkedOrSuccessfulPans() {
        var input=new ProspectingPanTests.Bar();
        var r=GoldPanning.reading(input,0,80,0);
        for(double fraction:new double[]{0,.1,1}) {
            var pan=PanYield.pan(r,PlacerHost.COARSE,fraction,0,.8);
            assertTrue(pan.find()||pan.pannedOut());
            assertEquals(LensCue.Tier.NEUTRAL,GoldPanning.residue(pan,r));
        }
        var spent=PanYield.pan(r,PlacerHost.COARSE,.1,.999,.8);
        assertTrue(spent.pannedOut());
        assertEquals(GoldPanning.colourLine(spent),GoldPanning.fieldLine(spent,r));
        assertEquals(LensCue.Tier.NEUTRAL,GoldPanning.residue(spent,r));
        input.gold=0;
        var dry=GoldPanning.reading(input,0,80,0);
        assertNull(dry);
        var empty=PanYield.pan(dry,PlacerHost.COARSE,1,0,0);
        assertEquals(GoldPanning.colourLine(empty),GoldPanning.fieldLine(empty,dry));
        assertEquals(LensCue.Tier.NEUTRAL,GoldPanning.residue(empty,dry));
        assertEquals(LensCue.Tier.NEUTRAL,GoldPanning.residue(empty,r));
    }

    @Test void onlyMeasuredColourInAnUnworkedBedEarnsStrongerGlints() {
        var reading=GoldPanning.reading(new ProspectingPanTests.Bar(),0,80,0);
        var tiers=Map.of(PanYield.Colour.TRACE,LensCue.Tier.TRACE,PanYield.Colour.GOOD,LensCue.Tier.CLEAR,
                PanYield.Colour.RICH,LensCue.Tier.RICH);
        for(var colour:tiers.keySet()) {
            var pan=new PanYield.Pan(.3,colour,false,null);
            assertEquals(tiers.get(colour),GoldPanning.residue(pan,reading));
            assertEquals(LensCue.Tier.NEUTRAL,GoldPanning.residue(pan,null));
            assertEquals(LensCue.Tier.NEUTRAL,GoldPanning.residue(new PanYield.Pan(.3,colour,true,null),reading));
        }
    }

    @Test void lensHasAnItemModelAndAllReadingsAreLocalized() throws IOException {
        var assets=Path.of("src/main/resources/assets/realistic_worldgen");
        var lang=JsonParser.parseString(Files.readString(assets.resolve("lang/en_us.json"))).getAsJsonObject();
        String prefix="message.realistic_worldgen.hand_lens.";
        for(var texture:Boxwork.values()) assertTrue(lang.has(prefix+texture.getSerializedName()));
        for(String key:Set.of("blue","green","float","ore","residue","coarse","fine","flour"))
            assertTrue(lang.has(prefix+key));
        for(String key:Set.of("item.realistic_worldgen.hand_lens","tooltip.realistic_worldgen.hand_lens.use",
                "tooltip.realistic_worldgen.hand_lens.pan","advancements.realistic_worldgen.prospecting.lens.title",
                "advancements.realistic_worldgen.prospecting.lens.description")) assertTrue(lang.has(key));
        for(String folder:Set.of("items","models/item"))
            assertTrue(Files.readString(assets.resolve(folder+"/hand_lens.json")).contains("realistic_worldgen:item/hand_lens"));
        assertTrue(Files.size(assets.resolve("textures/item/hand_lens.png"))>0);
    }

    @Test void aLensCanBeTheFirstSampleAndAlwaysCostsTwoBrassAndAPane() throws IOException {
        var data=Path.of("src/main/resources/data/realistic_worldgen");
        var recipe=JsonParser.parseString(Files.readString(data.resolve("recipe/hand_lens.json"))).getAsJsonObject();
        var items=recipe.getAsJsonArray("ingredients").asList().stream().map(e->e.getAsString()).sorted().toList();
        String lens="realistic_worldgen:hand_lens",brass="realistic_worldgen:brass_ingot";
        assertEquals(java.util.List.of("minecraft:glass_pane",brass,brass),items);
        assertEquals(lens,recipe.getAsJsonObject("result").get("id").getAsString());
        for(String page:Set.of("root","lens")) {
            var path=data.resolve("advancement/prospecting/"+page+".json");
            var note=JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            assertTrue(note.get("criteria").toString().contains(lens));
            var display=note.getAsJsonObject("display");
            assertFalse(display.get("announce_to_chat").getAsBoolean());
            assertFalse(display.get("show_toast").getAsBoolean());
        }
    }
}
