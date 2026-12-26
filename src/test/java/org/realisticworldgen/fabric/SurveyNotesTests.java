package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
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
import net.minecraft.world.level.saveddata.maps.MapDecorationTypes;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.SurveyNotes.*;

class SurveyNotesTests {
    @BeforeAll static void setup() {ProspectorTests.setup();}

    private static final PlanetConfig PLANET=new PlanetConfig(4096,64,12,.7,1,.45,63,PlanetConfig.Topology.BOUNDED,true);

    private static Component compass(String key) {return Component.translatable(SalmonReading.KEY+key);}

    static final class Field {
        final SurveyTableTests.Column column=new SurveyTableTests.Column();
        final SurveyTable.Lead lead=column.target;
        final BlockPos x=column.ore;
        final ItemStack map=ProspectorTests.offer(new ProspectorTests.Bed()).assemble();
        final MapItemSavedData paper=MapItemSavedData.createFresh(x.getX(),x.getZ(),(byte)1,true,true,Level.OVERWORLD);
        Component look(BlockPos feet) {return compare(map,SurveyTable.lead(map),feet,paper,PLANET);}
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
            assertEquals(text("level",text("at")),f.look(f.x));
            assertEquals(text("level",text("step",compass("west"))),f.look(f.x.atY(n.high()).east()));
            assertEquals(text("level",text("at")),f.look(f.x.atY(n.low())));
            assertEquals(text("above",text("at")),f.look(f.x.atY(n.high()+1)));
            assertEquals(text("below",text("at")),f.look(f.x.atY(n.low()-1)));
            assertFalse(n.tag().contains("depth"));
        }
    }

    @Test void heightIsHistoricalAndTiedToTheSameColumnAndPaper() {
        var f=new Field();
        var n=f.record(13);
        f.column.depth=3;
        int before=f.column.reads;
        assertEquals(text("level",text("off",compass("east"),64)),f.look(f.x.west(64)));
        assertEquals(text("off",compass("west"),65),f.look(f.x.east(64).south()));
        assertEquals(text("off",compass("south"),65),f.look(f.x.north(65)));
        assertEquals(text("unsupported"),compare(f.map,f.lead,f.x,null,PLANET));
        for(var bad:List.of(MapItemSavedData.createFresh(-104,-104,(byte)0,true,true,Level.OVERWORLD),
                MapItemSavedData.createFresh(-104,-104,(byte)1,true,true,Level.NETHER),
                MapItemSavedData.createFresh(480,480,(byte)1,true,true,Level.OVERWORLD)))
            assertEquals(text("unsupported"),compare(f.map,f.lead,f.x,bad,PLANET));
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
        assertEquals(text("uncertain"),compare(copy,f.lead,f.x,f.paper,PLANET));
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

    @Test void aFreshPurchaseGivesAllEightBearingsButOnlyTheLocalTableCanConfirm() {
        var f=new Field();
        f.map.set(DataComponents.CUSTOM_NAME,Component.literal("Old trail"));
        var original=f.map.copy();
        var colors=f.paper.colors.clone();
        String[] winds={"north","north-east","east","south-east","south","south-west","west","north-west"};
        int[] dx={0,60,100,60,0,-60,-100,-60},dz={-100,-80,0,80,100,80,0,-80};
        for(int i=0;i<winds.length;i++) {
            var from=f.x.offset(-dx[i],409,-dz[i]);
            assertEquals(text("off",compass(winds[i]),100),f.look(from));
            assertEquals(f.look(from),f.look(from.atY(-47)));
        }
        assertEquals(text("off",compass("west"),65),f.look(f.x.east(64).north()));
        assertEquals(text("near",text("off",compass("east"),64)),f.look(f.x.west(64)));
        assertEquals(text("near",text("step",compass("south-west"))),f.look(f.x.east().north()));
        assertEquals(text("near",text("at")),f.look(f.x.above(200)));
        assertArrayEquals(colors,f.paper.colors);
        assertTrue(ItemStack.matches(original,f.map));
        assertNull(read(f.map,f.lead));
        assertEquals(0,f.column.reads);

        // The same map at the same spot still needs a live, backed sample.
        SurveyTable.read(f.x,f.lead,f.paper,(x,z)->f.column,List::of,f.map,s->fail("unbacked discovery"));
        assertTrue(ItemStack.matches(original,f.map));
        f.record(12); // SurveyTable.sample with real pipe geometry, then the same note the table writes.
        assertEquals(text("level",text("at")),f.look(f.x));
        assertEquals(text("off",compass("north"),100),f.look(f.x.south(100)));
        SurveyTable.read(f.x,f.lead,f.paper,(x,z)->f.column,List::of,f.map,s->fail("stale discovery"));
        assertEquals(text("uncertain"),f.look(f.x.east(100)));
    }

    @Test void aMapNeedsItsOwnSupportedPaperAndOnlyValidNotesSupplyHeight() {
        var f=new Field();
        assertEquals(text("unsupported"),compare(f.map,f.lead,f.x,null,PLANET));
        assertEquals(text("unsupported"),compare(f.map,f.lead,f.x,f.paper,null));
        var nether=MapItemSavedData.createFresh(f.x.getX(),f.x.getZ(),(byte)1,true,true,Level.NETHER);
        assertEquals(text("unsupported"),compare(f.map,f.lead,f.x,nether,PLANET));
        f.record(9);
        f.map.set(DataComponents.MAP_ID,new MapId(44));
        assertEquals(text("near",text("at")),f.look(f.x));
        f.map.remove(DataComponents.MAP_DECORATIONS);
        assertNull(SurveyTable.lead(f.map));
        assertEquals(text("unsupported"),f.look(f.x));
    }

    @Test void theMapTeachesTheGestureBeforeAndAfterRecording() {
        var f=new Field();
        var lines=new ArrayList<Component>(List.of(Component.empty()));
        tooltip(f.map,lines);
        assertEquals(text("follow").getContents(),lines.get(1).getContents());
        assertTrue(lines.stream().anyMatch(c->c.getContents().equals(text("how").getContents())));
        f.record(2);
        lines=new ArrayList<>(List.of(Component.empty()));
        tooltip(f.map,lines);
        assertEquals(text("field").getContents(),lines.get(3).getContents());
        assertFalse(lines.stream().anyMatch(c->c.getContents().equals(text("follow").getContents())));
    }

    @Test void seamGuidanceNeverTreatsAnotherCopyOfTheTerrainAsTheMarkedColumn() {
        var f=new Field();
        var wrapped=new PlanetConfig(4096,64,12,.7,1,.45,63,PlanetConfig.Topology.WRAPPED,true);
        var cube=new PlanetConfig(4096,64,12,.7,1,.45,63,PlanetConfig.Topology.CUBE,true);
        assertEquals(text("near",text("at")),compare(f.map,f.lead,f.x,f.paper,cube));
        assertEquals(text("face"),compare(f.map,f.lead,f.x.east(4096),f.paper,cube));
        f.record(5);
        assertEquals(text("edge",compass("east")),compare(f.map,f.lead,f.x.east(2100),f.paper,wrapped));
        assertEquals(text("edge",compass("south")),compare(f.map,f.lead,f.x.south(2100),f.paper,wrapped));
        assertEquals(text("level",text("at")),compare(f.map,f.lead,f.x,f.paper,wrapped));
    }

    @Test void crossingTheSeamRequiresAnActualTransferAndALiteralX() {
        var wrapped=new PlanetConfig(4096,64,12,.7,1,.45,63,PlanetConfig.Topology.WRAPPED,true);
        var f=new Field();
        var target=new BlockPos(-2045,100,0);
        MapItemSavedData.addTargetDecoration(f.map,target,ProspectorRestock.MARKER+"diamond",MapDecorationTypes.RED_X);
        var lead=SurveyTable.lead(f.map);
        var paper=MapItemSavedData.createFresh(-2045,0,(byte)1,true,true,Level.OVERWORLD);
        assertNotNull(lead);
        assertEquals(text("edge",compass("east")),compare(f.map,lead,target.east(4096),paper,wrapped));
        int carried=(int)Math.floor(PlanetWrapping.wrap(2056.5,wrapped.side()));
        assertEquals(text("near",text("off",compass("west"),5)),
                compare(f.map,lead,new BlockPos(carried,100,0),paper,wrapped));
        assertEquals(text("near",text("at")),compare(f.map,lead,target,paper,wrapped));
        // A marker outside the transfer margin cannot be reached as a block underfoot.
        var beyond=new BlockPos(2056,100,0);
        MapItemSavedData.addTargetDecoration(f.map,beyond,ProspectorRestock.MARKER+"diamond",MapDecorationTypes.RED_X);
        var outside=SurveyTable.lead(f.map);
        assertNotNull(outside);
        paper=MapItemSavedData.createFresh(2056,0,(byte)1,true,true,Level.OVERWORLD);
        assertTrue(SurveyTable.supported(outside,paper));
        assertEquals(text("unsupported"),compare(f.map,outside,beyond.west(),paper,wrapped));
    }

    @Test void allMapActionsHaveTranslations() throws Exception {
        var lang=JsonParser.parseString(Files.readString(Path.of("src/main/resources/assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        for(var key:List.of("how","rock","depth","exposed","field","saved","uncertain","single","unsupported",
                "saved_surface","near","at","off","above","below","level","step","follow","face","edge")) assertTrue(lang.has(KEY+key),key);
    }
}
