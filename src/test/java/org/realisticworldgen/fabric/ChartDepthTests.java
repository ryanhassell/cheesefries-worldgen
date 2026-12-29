package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.saveddata.maps.MapId;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.Deposits.Ore.DIAMOND;

class ChartDepthTests {
    static final String KEY="map.realistic_worldgen.prospector.";
    private static JsonObject lang;

    @BeforeAll static void setup() throws IOException {
        ProspectorTests.setup();
        lang=JsonParser.parseString(Files.readString(Path.of(
                "src/main/resources/assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
    }

    private static String english(Component line) {
        var text=assertInstanceOf(TranslatableContents.class,line.getContents());
        assertEquals(0,text.getArgs().length);
        return lang.get(text.getKey()).getAsString();
    }

    private static List<Component> buy(BlockPos pos,int depth,MineralSurvey.Loaded chunks) {
        var bag=new Inventory(null,new EntityEquipment());
        bag.setItem(0,new ItemStack(Items.COMPASS));
        bag.setItem(1,new ItemStack(Items.EMERALD,26));
        var hit=new MineralSurvey.Find(DIAMOND,pos,depth);
        var draft=new ProspectorOrders.Draft(hit,new byte[128*128]);
        var ids=new AtomicInteger();
        var map=ProspectorOrders.complete(bag,16,draft,chunks,()->true,data->new MapId(ids.incrementAndGet())).chart();
        assertEquals(new SurveyTable.Lead(DIAMOND,pos.getX(),pos.getZ()),SurveyTable.lead(map));
        assertEquals(1,ids.get());
        assertEquals(1,bag.getTimesChanged());
        assertTrue(bag.isEmpty());
        assertFalse(map.has(DataComponents.CUSTOM_DATA));
        var lines=new ArrayList<Component>();
        map.get(DataComponents.LORE).addToTooltip(Item.TooltipContext.EMPTY,lines::add,TooltipFlag.NORMAL,map);
        assertEquals(2,lines.size());
        return lines;
    }

    @Test void distantOrderWarnsOnlyBelowTheActualLimit() {
        var pos=new BlockPos(-18030,97,42005);
        for(int depth:new int[]{0,12,13,64,65,119}) {
            var lines=buy(pos,depth,(x,z)->null);
            assertTrue(english(lines.getFirst()).contains(depth<=12?"up to 12":depth<=64?"13–64":"over 64"),"depth "+depth);
            if(depth>64) {
                assertTrue(english(lines.getLast()).contains("Check X stops "+MineralSurvey.DEPTH));
                assertEquals(Component.empty().withStyle(ChatFormatting.GOLD).getStyle().getColor(),
                        lines.getLast().getStyle().getColor());
            } else assertEquals(Component.translatable(KEY+"survey").getContents(),lines.getLast().getContents());
        }
    }

    @Test void aLoadedShallowerReplacementUsesTheFinalWitness() {
        var bed=new ProspectorTests.Bed();
        var found=bed.find();
        bed.top=found.surface().getY()-found.depth()+12;
        var surface=found.surface().atY(bed.top);
        // No block below this pipe can match. Revalidation must find the shallow one.
        int below=bed.top-ProspectorTests.PIPE.minY+1;
        assertTrue(below>64);
        assertTrue(english(buy(surface,below,bed).getFirst()).contains("up to 12"));
    }

    @Test void loadedChartMeasuresTheSameOreBelowTodaysSurface() {
        var bed=new ProspectorTests.Bed();
        var draft=bed.find();
        var ore=draft.surface().below(draft.depth());
        for(int depth:new int[]{0,12,13,64,65}) {
            bed.top=ore.getY()+depth;
            var lines=buy(draft.surface(),draft.depth(),bed);
            String band=depth<=12?"up to 12":depth<=64?"13–64":"over 64";
            assertTrue(english(lines.getFirst()).contains(band),"current depth "+depth);
            assertEquals(depth>64,english(lines.getLast()).contains("Check X stops"));
        }
    }

    @Test void aLoweredSurfaceCanBringTheNextBlockWithinCheckXRange() {
        var bed=new ProspectorTests.Bed();
        var original=bed.find();
        var ore=original.surface().below(original.depth());
        bed.top=ore.getY()+12;
        // The old target above this cut is gone. The remaining ore was 65 below the old surface.
        var oldTop=ore.above(65);
        var lead=new SurveyTable.Lead(DIAMOND,ore.getX(),ore.getZ());
        assertEquals(12,SurveyTable.sample(lead,bed,()->List.of(ProspectorTests.PIPE)).depth());
        assertTrue(english(buy(oldTop,1,bed).getFirst()).contains("up to 12"));
    }

    @Test void legacyMapsPromiseNoUpperBound() {
        assertTrue(lang.get(KEY+"deep").getAsString().contains("deeper than 12"));
        assertFalse(lang.get(KEY+"deep").getAsString().contains("64"));
    }

    @Test void freshAndAnnotatedChartsGiveTableInstructions() {
        var field=new SurveyNotesTests.Field();
        for(boolean recorded:new boolean[]{false,true}) {
            if(recorded) assertNotNull(field.record(13));
            var lines=new ArrayList<Component>(List.of(Component.empty()));
            SurveyNotes.tooltip(field.map,lines);
            var hint=english(lines.get(recorded?3:1));
            assertFalse(hint.contains("lens"));
            assertTrue(hint.contains(recorded?"Check X":SurveyTable.RANGE+" blocks horizontally"));
        }
    }
}
