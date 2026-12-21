package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemCooldowns;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.FieldSurvey.Clue;
import org.realisticworldgen.fabric.FieldSurvey.Sample;
import org.realisticworldgen.planet.Deposits.Ore;

import static org.junit.jupiter.api.Assertions.*;

class HillsideStudyTests {
    @BeforeAll static void setup() {StreakTestingTests.setup();}
    static final BlockPos PILE=new BlockPos(-22,74,13);
    record Site(Ore ore,Clue loose,Clue host,String block) {}
    static final List<Site> SITES=List.of(
            new Site(Ore.RUBY,Clue.RUBY,Clue.RUBY_MARBLE,"realistic_worldgen:marble"),
            new Site(Ore.SAPPHIRE,Clue.SAPPHIRE,Clue.SAPPHIRE_BASALT,"minecraft:basalt"),
            new Site(Ore.SAPPHIRE,Clue.SAPPHIRE,Clue.SAPPHIRE_BASALT,"minecraft:smooth_basalt"),
            new Site(Ore.PLATINUM,Clue.PLATINUM,Clue.PLATINUM_REEF,"realistic_worldgen:peridotite"),
            new Site(Ore.PLATINUM,Clue.PLATINUM,Clue.PLATINUM_REEF,"realistic_worldgen:serpentinite"));

    // As in FieldSurveyTests, use a vanilla carrier for the lens components.
    static ItemStack blank() {return new ItemStack(Items.COMPASS);}
    static ItemStack rub(Ore ore) {return StreakTesting.rub(new ItemStack(Items.BRICK),ore).replacement();}

    @Test void realRubbingAndHostSurviveTransferAndStillNeedAnExposedOreWitness() {
        for(var site:SITES) {
            var lens=blank();
            var brick=rub(site.ore);
            var original=brick.copy();
            assertNotNull(HillsideStudy.start(lens,PILE,brick,new ItemCooldowns()));
            var recorded=ProspectorGuideTests.reload(lens);
            var notes=FieldSurvey.read(recorded);
            assertEquals(new Sample(site.loose,PILE),notes.first());
            assertNull(notes.second());
            assertNull(RiverSamples.active(notes));
            var second=HillsideStudy.outcrop(notes,ProspectorGuideTests.reload(brick),site.block);
            assertEquals(site.host,second);
            var rock=PILE.east(32);
            FieldSurvey.record(recorded,new Sample(second,rock));
            var shared=ProspectorGuideTests.reload(recorded);
            var pair=FieldSurvey.read(shared);
            assertEquals(site.ore,pair.target());
            assertEquals(new Sample(site.host,rock),pair.anchor());
            assertNull(RiverSamples.active(pair));
            var saved=shared.copy();
            FieldSurvey.finish(shared,rock.east(49),site.ore,()->fail("outside site"),()->fail("distant award"));
            FieldSurvey.finish(shared,rock,site.ore,()->false,()->fail("placed ore"));
            assertTrue(ItemStack.matches(saved,shared));
            assertTrue(FieldSurvey.finish(shared,rock.east(48),site.ore,()->true,()->true)
                    .toString().contains(".verified"));
            assertNull(FieldSurvey.read(shared));
            assertTrue(ItemStack.matches(original,brick));
        }
    }

    @Test void lastTickAfterClearingKeepsTheRubbingAndTeachesRecoveryWithoutExtendingCooldown() {
        for(int elapsed:new int[]{11,12}) {
            var lens=blank();
            var cooldowns=new ItemCooldowns();
            FieldSurvey.record(lens,new Sample(Clue.SAPPHIRE,PILE));
            FieldSurvey.clear(lens);
            cooldowns.addCooldown(lens,12);
            for(int tick=0;tick<elapsed;tick++) cooldowns.tick();
            assertEquals(elapsed==11,cooldowns.isOnCooldown(lens));
            var brick=rub(Ore.RUBY);
            var saved=brick.copy();
            var line=HillsideStudy.start(lens,PILE,brick,cooldowns);
            if(elapsed==11) {
                assertEquals(StreakTesting.text("recover"),line);
                assertNull(FieldSurvey.read(lens));
                assertTrue(cooldowns.isOnCooldown(lens));
                cooldowns.tick();
                assertFalse(cooldowns.isOnCooldown(lens));
                // The marked brick is already useful. A second rub only compares.
                assertTrue(StreakTesting.rub(brick,Ore.RUBY).replacement().isEmpty());
                assertNull(HillsideStudy.outcrop(FieldSurvey.read(lens),brick,"realistic_worldgen:marble"));
                // FieldSurvey.inspect records this sample when the player sneak-uses the lens on the pile.
                FieldSurvey.record(lens,new Sample(Clue.RUBY,PILE));
            } else {
                assertEquals(StreakTesting.text("logged.ruby"),line);
                assertTrue(cooldowns.isOnCooldown(lens));
            }
            var notes=FieldSurvey.read(lens);
            assertEquals(new Sample(Clue.RUBY,PILE),notes.first());
            assertNull(notes.second());
            var host=HillsideStudy.outcrop(notes,brick,"realistic_worldgen:marble");
            assertEquals(Clue.RUBY_MARBLE,host);
            FieldSurvey.record(lens,new Sample(host,PILE.east(32)));
            assertEquals(Ore.RUBY,FieldSurvey.read(lens).target());
            assertTrue(ItemStack.matches(saved,brick));
            var vein=PILE.east(33);
            assertTrue(FieldSurvey.finish(lens,vein,Ore.RUBY,()->true,()->true).toString().contains(".verified"));
            FieldSurvey.finish(lens,vein,Ore.RUBY,()->fail("repeat verification"),()->fail("second grant"));
        }
    }

    @Test void existingLooseNotesCanResumeButWrongRockOrRubbingCannotAdvanceThem() {
        var lens=blank();
        var basalt=Blocks.BASALT.defaultBlockState();
        var brick=rub(Ore.SAPPHIRE);
        assertNull(FieldSurvey.outcrop(lens,brick,basalt));
        FieldSurvey.record(lens,new Sample(Clue.SAPPHIRE,PILE));
        var original=lens.copy();
        assertNull(FieldSurvey.outcrop(lens,ItemStack.EMPTY,basalt));
        assertNull(FieldSurvey.outcrop(lens,rub(Ore.RUBY),basalt));
        assertNull(FieldSurvey.outcrop(lens,brick.copyWithCount(2),basalt));
        assertNull(FieldSurvey.outcrop(lens,StreakTesting.clean(brick).replacement(),basalt));
        assertNull(FieldSurvey.outcrop(lens,brick,Blocks.STONE.defaultBlockState()));
        assertEquals(Clue.SAPPHIRE_BASALT,FieldSurvey.outcrop(lens,brick,basalt));
        assertEquals(Clue.SAPPHIRE_BASALT,FieldSurvey.outcrop(lens,brick,Blocks.SMOOTH_BASALT.defaultBlockState()));
        var wrong=HillsideStudy.outcrop(FieldSurvey.read(lens),brick,"realistic_worldgen:marble");
        assertEquals(FieldSurvey.text("other.sapphire"),FieldSurvey.record(lens,new Sample(wrong,PILE.east())));
        for(var p:List.of(PILE.above(),PILE.east(33),new BlockPos(Integer.MAX_VALUE,0,13)))
            FieldSurvey.record(lens,new Sample(Clue.SAPPHIRE_BASALT,p));
        assertTrue(ItemStack.matches(original,lens));
    }

    @Test void noAccidentalOverwriteOrExchangeOfBankAndOutcropEvidence() {
        for(var site:SITES) {
            var brick=rub(site.ore);
            var lens=blank();
            FieldSurvey.record(lens,new Sample(site.host,PILE));
            assertNull(FieldSurvey.read(lens));
            FieldSurvey.record(lens,new Sample(Clue.valueOf("PAN_"+site.ore.name()),PILE));
            var saved=lens.copy();
            var cooldowns=new ItemCooldowns();
            assertNull(HillsideStudy.start(lens,PILE,brick,cooldowns));
            cooldowns.addCooldown(lens,1);
            assertNull(HillsideStudy.start(lens,PILE,brick,cooldowns));
            assertNull(HillsideStudy.outcrop(FieldSurvey.read(lens),brick,site.block));
            FieldSurvey.record(lens,new Sample(site.host,PILE.east(8)));
            assertTrue(ItemStack.matches(saved,lens));
        }
        var lens=blank();
        assertNull(HillsideStudy.start(lens,PILE,rub(Ore.EMERALD),new ItemCooldowns()));
        CustomData.update(DataComponents.CUSTOM_DATA,lens,t->t.putString(FieldSurvey.TAG,"unknown format"));
        var old=lens.copy();
        assertNull(HillsideStudy.start(lens,PILE,rub(Ore.RUBY),new ItemCooldowns()));
        assertTrue(ItemStack.matches(old,lens));
    }

    @Test void eachRouteTeachesTheFieldActionAndKeepsTableAndCleaningLines() throws Exception {
        var file=Path.of("src/main/resources/assets/realistic_worldgen/lang/en_us.json");
        var lang=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        assertTrue(lang.has(StreakTesting.KEY+"recover"));
        assertTrue(lang.has(StreakTesting.KEY+"first"));
        for(var site:SITES) {
            var lines=new ArrayList<Component>(List.of(Component.empty()));
            StreakTesting.tooltip(rub(site.ore),lines);
            for(String key:List.of("study","clean","first","outcrop."+site.ore.id()))
                assertTrue(lines.stream().anyMatch(line->line.getContents().equals(StreakTesting.text(key).getContents())));
            assertTrue(lang.has(FieldSurvey.KEY+"kind."+site.host.id()));
            assertTrue(lang.has(StreakTesting.KEY+"logged."+site.ore.id()));
            assertTrue(lang.has(StreakTesting.KEY+"outcrop."+site.ore.id()));
        }
    }
}
