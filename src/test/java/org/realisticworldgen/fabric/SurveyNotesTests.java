package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.SurveyNotes.*;

class SurveyNotesTests {
    @BeforeAll static void setup() {ProspectorTests.setup();}

    static final class Field {
        final SurveyTableTests.Column column=new SurveyTableTests.Column();
        final SurveyTable.Lead lead=column.target;
        final BlockPos x=column.ore;
        final ItemStack map=ProspectorTests.offer(new ProspectorTests.Bed()).assemble();
        final MapItemSavedData paper=MapItemSavedData.createFresh(x.getX(),x.getZ(),(byte)1,true,true,Level.OVERWORLD);
        Note record(int depth) {
            column.depth=depth;
            var sample=SurveyTable.sample(lead,column,()->List.of(ProspectorTests.PIPE));
            assertNotNull(sample);
            assertEquals(lead,SurveyTable.lead(map));
            save(map,lead,sample,Component.literal("Diamond Ore"));
            return read(map,lead);
        }
    }

    @Test void readingsCoverTheSameBandsAsTheTableAndNeverRecordExactBuriedDepth() {
        var f=new Field();
        for(int depth=0;depth<=64;depth++) {
            var n=f.record(depth);
            assertNotNull(n);
            assertEquals(depth==0?0:(depth-1)/4*4+1,n.first());
            assertEquals(depth==0?0:3,n.high()-n.low());
            assertEquals(text("level",text("at")),compare(n,f.x,f.paper));
            assertEquals(text("level",text("off")),compare(n,f.x.atY(n.high()).east(),f.paper));
            assertEquals(text("level",text("at")),compare(n,f.x.atY(n.low()),f.paper));
            assertEquals(text("above",text("at")),compare(n,f.x.atY(n.high()+1),f.paper));
            assertEquals(text("below",text("at")),compare(n,f.x.atY(n.low()-1),f.paper));
            assertFalse(n.tag().contains("depth"));
        }
    }

    @Test void heightIsHistoricalAndTiedToTheSameColumnAndPaper() {
        var f=new Field();
        var n=f.record(13);
        f.column.depth=3;
        int before=f.column.reads;
        assertEquals(text("level",text("off")),compare(n,f.x.west(64),f.paper));
        assertEquals(text("near"),compare(n,f.x.east(64).south(),f.paper));
        assertEquals(text("near"),compare(n,f.x.north(65),f.paper));
        assertEquals(text("unsupported"),compare(n,f.x,null));
        for(var bad:List.of(MapItemSavedData.createFresh(-104,-104,(byte)0,true,true,Level.OVERWORLD),
                MapItemSavedData.createFresh(-104,-104,(byte)1,true,true,Level.NETHER),
                MapItemSavedData.createFresh(480,480,(byte)1,true,true,Level.OVERWORLD)))
            assertEquals(text("unsupported"),compare(n,f.x,bad));
        assertEquals(before,f.column.reads);
        assertEquals(n,read(f.map,f.lead));
        assertEquals(1,f.record(3).first());
    }

    @Test void aSinglePersonalRecordSurvivesNbtWithTheOriginalNameAndUnrelatedTags() {
        var f=new Field();
        var sale=ProspectorTests.offer(new ProspectorTests.Bed());
        assertNull(read(f.map,f.lead));
        f.map.set(DataComponents.CUSTOM_NAME,Component.literal("Old cut"));
        CustomData.update(DataComponents.CUSTOM_DATA,f.map,t->t.putInt("crew",3));
        var note=f.record(23);
        var ops=RegistryOps.create(NbtOps.INSTANCE,RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY));
        var copy=ItemStack.CODEC.parse(ops,ItemStack.CODEC.encodeStart(ops,f.map).getOrThrow()).getOrThrow();
        assertTrue(ItemStack.matches(f.map,copy));
        assertEquals(note,read(copy,SurveyTable.lead(copy)));
        assertEquals("Old cut",copy.getHoverName().getString());
        assertEquals(3,copy.get(DataComponents.CUSTOM_DATA).copyTag().getIntOr("crew",0));
        assertNull(read(sale.assemble(),f.lead));
        unconfirmed(copy,f.lead);
        assertEquals(text("uncertain"),compare(read(copy,f.lead),f.x,f.paper));
        assertEquals(note,read(f.map,f.lead));
    }

    @Test void rejectMovedMarkersAlteredIdsAndCorruptReadings() {
        var f=new Field();
        f.record(1);
        for(Consumer<CompoundTag> change:List.<Consumer<CompoundTag>>of(t->t.putInt("x",3),t->t.putInt("z",5),
                t->t.putInt("first",2),t->t.putInt("first",65),t->t.putInt("surface",Integer.MIN_VALUE),
                t->t.putString("rock","minecraft:iron_ore"),t->t.putString("rock","bad id"),t->t.remove("uncertain"))) {
            var copy=f.map.copy();
            CustomData.update(DataComponents.CUSTOM_DATA,copy,data->change.accept(data.getCompoundOrEmpty(TAG)));
            assertNull(read(copy,SurveyTable.lead(copy)));
        }
        f.map.set(DataComponents.MAP_ID,new MapId(44));
        assertNull(read(f.map,SurveyTable.lead(f.map)));
        f.map.remove(DataComponents.MAP_DECORATIONS);
        assertNull(read(f.map,SurveyTable.lead(f.map)));
    }

    @Test void anInconclusiveLocalRecheckIsDifferentFromAnUnloadedOrDistantSite() {
        var f=new Field();
        var note=f.record(27);
        var original=f.map.copy();
        MineralSurvey.Loaded never=(cx,cz)->fail("unexpected chunk lookup");
        SurveyTable.read(f.x.west(65),f.lead,f.paper,never,List::of,f.map);
        SurveyTable.read(f.x,f.lead,null,never,List::of,f.map);
        SurveyTable.read(f.x,f.lead,f.paper,(x,z)->null,List::of,f.map);
        var stack=f.map.copyWithCount(2);
        assertEquals(text("single"),SurveyTable.read(f.x,f.lead,f.paper,never,List::of,stack));
        assertEquals(note,read(stack,f.lead));
        var mined=new ProspectorTests.Bed();
        mined.mined=true;
        SurveyTable.read(f.x,f.lead,f.paper,mined,List::of);
        assertTrue(ItemStack.matches(original,f.map));
        SurveyTable.read(f.x,f.lead,f.paper,mined,List::of,f.map);
        var stale=read(f.map,f.lead);
        assertTrue(stale.uncertain());
        assertEquals(note.rock(),stale.rock());
        assertEquals(note,f.record(27));
    }

    @Test void allMapActionsHaveTranslations() throws Exception {
        var lang=JsonParser.parseString(Files.readString(Path.of("src/main/resources/assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        for(var key:List.of("how","rock","depth","exposed","field","saved","uncertain","single","unsupported",
                "saved_surface","near","at","off","above","below","level")) assertTrue(lang.has(KEY+key),key);
    }
}
