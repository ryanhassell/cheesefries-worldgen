package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.MapDecorations;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.maps.*;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits;
import org.realisticworldgen.planet.Deposits.Ore;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.ProspectorTests.PIPE;
import static org.realisticworldgen.fabric.SurveyTable.*;

class SurveyTableTests {
    @BeforeAll static void setup() {ProspectorTests.setup();}

    @Test void anExistingMasterOfferAndRenamedCopiesKeepTheSameLead() {
        var bed=new ProspectorTests.Bed();
        var sale=ProspectorTests.offer(bed);
        var stack=sale.assemble();
        var id=stack.get(DataComponents.MAP_ID);
        var target=lead(stack);
        assertNotNull(target);
        assertEquals(Ore.DIAMOND,target.ore());
        stack.set(DataComponents.CUSTOM_NAME,Component.literal("South hillside"));
        assertEquals(target,lead(stack));
        assertEquals(target,lead(sale.assemble()));
        var sample=sample(target,bed,()->List.of(PIPE));
        assertNotNull(sample);
        assertEquals(Blocks.DIAMOND_ORE,sample.rock());
        assertEquals(bed.find().depth(),sample.depth());
        assertEquals(id,sale.getResult().get(DataComponents.MAP_ID));
        assertEquals(0,sale.getUses());
        bed.mined=true;
        assertNull(sample(target,bed,SurveyTableTests::never));
        bed.mined=false;bed.wrong=true;
        assertNull(sample(target,bed,SurveyTableTests::never));
    }

    @Test void ignoreOrdinaryAmbiguousAndMalformedMaps() {
        var stack=new ItemStack(Items.FILLED_MAP);
        var valid=new MapDecorations.Entry(MapDecorationTypes.RED_X,-104,-104,0);
        var other=new MapDecorations.Entry(MapDecorationTypes.RED_MARKER,-104,-104,0);
        var name=ProspectorRestock.MARKER+"diamond";
        stack.set(DataComponents.MAP_DECORATIONS,new MapDecorations(Map.of(name,valid)));
        assertNull(lead(stack));
        stack.set(DataComponents.MAP_ID,new MapId(-1));
        assertNull(lead(stack));
        stack.set(DataComponents.MAP_ID,new MapId(0));
        assertNotNull(lead(stack));
        for(var key:List.of("treasure","prospect/uranium","prospect/unknown","prospect/","prospect/anthracite")) {
            stack.set(DataComponents.MAP_DECORATIONS,new MapDecorations(Map.of(key,valid)));
            assertNull(lead(stack),key);
        }
        for(var pos:new double[]{Double.NaN,Double.POSITIVE_INFINITY,-104.5,-30_000_000,30_000_000}) {
            var bad=new MapDecorations.Entry(MapDecorationTypes.RED_X,pos,-104,0);
            stack.set(DataComponents.MAP_DECORATIONS,new MapDecorations(Map.of(name,bad)));
            assertNull(lead(stack));
        }
        stack.set(DataComponents.MAP_DECORATIONS,new MapDecorations(Map.of(name,other)));
        assertNull(lead(stack));
        for(var key:List.of("prospect/coal","treasure")) {
            stack.set(DataComponents.MAP_DECORATIONS,new MapDecorations(Map.of(name,valid,key,valid)));
            assertNull(lead(stack));
        }
        stack.set(DataComponents.MAP_DECORATIONS,new MapDecorations(Map.of(name,valid,"camp",other)));
        assertNotNull(lead(stack));
        assertNull(lead(ItemStack.EMPTY));
    }

    private static List<Deposit> never() {return fail("no geology expected");}

    @Test void rejectInvalidPaperAndDistantTablesBeforeAnyChunkLookup() {
        var p=new BlockPos(-104,90,-104);
        var marker=new Lead(Ore.DIAMOND,-104,-104);
        MineralSurvey.Loaded never=(x,z)->fail("unexpected chunk");
        var paper=MapItemSavedData.createFresh(-104,-104,(byte)1,true,true,Level.OVERWORLD);
        var missing=read(p,marker,null,never,SurveyTableTests::never);
        assertTrue(missing.toString().contains(".unsupported"));
        for(var bad:List.of(MapItemSavedData.createFresh(300,300,(byte)1,true,true,Level.OVERWORLD),
                MapItemSavedData.createFresh(-104,-104,(byte)1,true,true,Level.NETHER),
                MapItemSavedData.createFresh(-104,-104,(byte)0,true,true,Level.OVERWORLD)))
            assertEquals(missing,read(p,marker,bad,never,SurveyTableTests::never));
        for(var far:List.of(p.offset(RANGE+1,0,0),p.offset(0,0,-RANGE-1),p.offset(RANGE,0,1)))
            assertTrue(read(far,marker,paper,never,SurveyTableTests::never).toString().contains(".nearby"));
        var calls=new AtomicInteger();
        var absent=read(p.offset(-RANGE,100,0),marker,paper,(cx,cz)->{
            assertEquals(-7,cx);assertEquals(-7,cz);calls.incrementAndGet();return null;
        },SurveyTableTests::never);
        assertTrue(absent.toString().contains(".unloaded"));
        assertEquals(1,calls.get());
    }

    // A single actual ore cell in the same primary diamond pipe, under variable cover.
    static final class Column implements MineralSurvey.Ground {
        final MineralSurvey.Find find=new ProspectorTests.Bed().find();
        final BlockPos ore=find.surface().below(find.depth());
        final Lead target=new Lead(Ore.DIAMOND,ore.getX(),ore.getZ());
        int depth=12,reads;
        boolean border,decoys;
        Block hazard;
        int at=1;
        @Override public boolean inside(int x,int z) {return !border;}
        @Override public int height(int x,int z) {return ore.getY()+depth;}
        @Override public BlockState state(int x,int y,int z) {
            reads++;
            assertEquals(ore.getX(),x);assertEquals(ore.getZ(),z);
            int down=height(x,z)-y;
            if(hazard!=null&&down==at) return hazard.defaultBlockState();
            if(down<0) return Blocks.AIR.defaultBlockState();
            if(down==depth||decoys) return Blocks.DIAMOND_ORE.defaultBlockState();
            return Blocks.STONE.defaultBlockState();
        }
        @Override public Ore ore(BlockState state) {return state.is(Blocks.DIAMOND_ORE)?Ore.DIAMOND:null;}
    }

    @Test void coldChecksNeverBuildGeologyOrInvalidateAStoredReading() {
        var model=new PlanetModel(847L,new PlanetConfig(4096,64,12,.7,1,.45,63,PlanetConfig.Topology.BOUNDED,true));
        var f=new SurveyNotesTests.Field();
        var old=f.record(27);
        assertNotNull(old);
        var before=f.map.copy();
        var retry=Component.translatable("menu.realistic_worldgen.prospector.order.cold");
        f.column.reads=0;
        for(int depth:List.of(27,65)) {
            f.column.depth=depth;
            var cold=readyGeology(model,f.lead);
            assertEquals(retry,read(f.x,f.lead,f.paper,(cx,cz)->f.column,cold));
            assertEquals(retry,read(f.x,f.lead,f.paper,(cx,cz)->f.column,cold,f.map,s->fail("discovery")));
            assertEquals(Component.translatable("message.realistic_worldgen.prospecting_table.unloaded"),
                    read(f.x,f.lead,f.paper,(cx,cz)->null,cold,f.map));
        }
        assertNull(model.derived(Deposits.class));
        assertEquals(0,f.column.reads);
        assertTrue(ItemStack.matches(before,f.map));
        assertEquals(old,SurveyNotes.read(f.map,f.lead));
        // A ready, loaded negative recheck must still mark the note as uncertain.
        f.column.depth=27;
        read(f.x,f.lead,f.paper,(cx,cz)->f.column,List::of,f.map);
        assertTrue(SurveyNotes.read(f.map,f.lead).uncertain());
    }

    @Test void oneColumnOneBodyListAndNoDeeperThanTheMerchantsLimit() {
        var b=new Column();
        for(int depth:new int[]{0,1,4,5,12,13,63,64}) {
            b.depth=depth;b.reads=0;
            var count=new AtomicInteger();
            var match=sample(b.target,b,()->{count.incrementAndGet();return List.of(PIPE);});
            assertEquals(depth,match.depth());
            assertEquals(1,count.get());assertEquals(depth+3,b.reads);
        }
        b.depth=65;b.reads=0;
        assertNull(sample(b.target,b,SurveyTableTests::never));
        assertEquals(67,b.reads);
        b.decoys=true;b.reads=0;
        var calls=new AtomicInteger();
        assertNull(sample(b.target,b,()->{calls.incrementAndGet();return List.of(PIPE.shifted(256,256));}));
        assertEquals(1,calls.get());assertEquals(67,b.reads);
    }

    @Test void barriersAndUnbackedPlacementsGiveNoConfirmation() {
        var b=new Column();
        b.border=true;
        assertNull(sample(b.target,b,SurveyTableTests::never));assertEquals(0,b.reads);
        b.border=false;
        assertNull(sample(b.target,b,List::of));
        for(var hazard:List.of(Blocks.WATER,Blocks.LAVA,Blocks.BEDROCK,Blocks.VOID_AIR)) {
            b.hazard=hazard;assertNull(sample(b.target,b,SurveyTableTests::never));
        }
        b.at=0;
        for(var hazard:List.of(Blocks.WATER,Blocks.MAGMA_BLOCK,Blocks.BEDROCK,Blocks.AIR)) {
            b.hazard=hazard;assertNull(sample(b.target,b,SurveyTableTests::never));
        }
        b.hazard=Blocks.STONE;
        for(int air:List.of(-1,-2)) {b.at=air;assertNull(sample(b.target,b,SurveyTableTests::never));}
    }

    @Test void theMapAndTableTeachTheCheck() throws Exception {
        var lang=JsonParser.parseString(Files.readString(Path.of("src/main/resources/assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        assertTrue(lang.get("map.realistic_worldgen.prospector.survey").getAsString().contains("prospecting table"));
        for(String key:List.of("nearby","unloaded","unsupported","unconfirmed","exposed","depth"))
            assertTrue(lang.has("message.realistic_worldgen.prospecting_table."+key));
    }

    @Test void tablePromptsExplainGuideAnnotationAndRespectTheSilentLens() throws Exception {
        var lang=JsonParser.parseString(Files.readString(Path.of("src/main/resources/assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        for(String hint:List.of("tip","land_tip")) {
            String compare=lang.get(PanChart.KEY+hint).getAsString().toLowerCase(java.util.Locale.ROOT);
            assertTrue(compare.contains("table")&&compare.contains("near x")&&!compare.contains("lens"),hint);
        }
        for(String key:List.of(SurveyNotes.KEY+"how",SurveyNotes.KEY+"uncertain",PanChart.KEY+"check",PanChart.KEY+"land_check")) {
            String write=lang.get(key).getAsString().toLowerCase(java.util.Locale.ROOT);
            assertTrue(write.contains("chart first")&&write.contains("guide second")&&!write.contains("lens"),key);
        }
        for(String hint:List.of("follow","field")) {
            String help=lang.get(SurveyNotes.KEY+hint).getAsString().toLowerCase(java.util.Locale.ROOT);
            assertFalse(help.contains("in air")||help.contains("lens"),hint);
            assertTrue(help.contains(hint.equals("follow")?"table range":"check x"),hint);
        }
    }
}
