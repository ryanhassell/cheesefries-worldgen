package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import net.minecraft.SharedConstants;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootTable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits;
import org.realisticworldgen.planet.Deposits.Type;
import org.realisticworldgen.planet.Geology.Province;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetConfig.Topology;
import org.realisticworldgen.planet.PlanetModel.Sample;
import org.realisticworldgen.planet.Sediment;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.JadeCobble.*;

class JadeCobbleTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    static final double DRY=Double.NEGATIVE_INFINITY;
    static Sample sample(int y,double water,double river,double distance,double fall) {
        return new Sample(y,water,.5,.5,0,0,0,1,0,0,Sediment.GRAVEL,0,0,distance,river,fall,0,0,0,0,0);
    }
    static Deposit pod(Type type,int x,double y,int seed) {
        return new Deposit(type,seed,x,8,y,9,6,4,.4,0,0,0,0,false,false,Province.ULTRAMAFIC);
    }

    static class Bed implements River,DepositBlocks.Store {
        PlanetConfig config=PlanetConfig.Size.SMALL.config();
        int minX,tiles,columns;
        Deposit d=pod(Type.SERPENTINE_JADE,-24,81,37),anchor;
        Province rock=Province.ULTRAMAFIC;
        Sample bank=sample(96,DRY,82,1.7,DRY),bed=sample(80,81,81,.65,DRY);
        Channel up=new Channel(5,.25,6),down=new Channel(5,.75,6);
        BlockState floor=Blocks.GRAVEL.defaultBlockState(),water=Blocks.WATER.defaultBlockState(),sky=Blocks.AIR.defaultBlockState();
        public PlanetConfig config() {return config;}
        public Deposit anchor() {return anchor;}
        public boolean gravel(BlockState state) {return state.is(Blocks.GRAVEL);}
        public Deposit[] tile(int tx,int tz) {
            tiles++;
            return d!=null&&Math.floorDiv((int)Math.floor(d.x),Deposits.TILE)==tx&&tz==0?new Deposit[]{d}:new Deposit[0];
        }
        public Sample column(int x,int z) {columns++;return x<minX?bank:bed;}
        public Province province(int x,int z) {return rock;}
        public Channel channel(int x,int z) {return x<minX?up:down;}
        final HashSet<Integer> tried=new HashSet<>();
        int top(int x,int z) {
            assertTrue(x>=minX&&x<minX+16&&z>=0&&z<16,"foreign column");
            assertTrue(tried.add(x-minX+16*z),"duplicate trial");
            return 80;
        }
        public BlockState get(int x,int y,int z) {
            assertTrue(x>=minX&&x<minX+16&&z>=0&&z<16,"foreign read");
            return switch(y) {case 80->floor;case 81->water;case 82->sky;default->throw new AssertionError(y);};
        }
        public void set(int x,int y,int z,BlockState state) {fail("selection wrote");}
        public void brushable(int x,int y,int z,long seed,ResourceKey<LootTable> key) {fail("no brushing");}
        Landing pick() {
            tiles=columns=0;tried.clear();
            var result=find(this,minX,0,this::top,this);
            assertTrue(tiles<=4&&tried.size()<=TRIES&&columns<=5+TRIES);
            return result;
        }
    }

    @Test void onlyAnIncomingBranchOrEarlierPointOnThisReachCanSupply() {
        var b=new Bed();
        var first=b.pick();
        assertNotNull(first);
        assertEquals(first,b.pick());
        assertEquals(2,first.pieces());
        assertEquals(81,first.y());
        b.down=new Channel(5,.25,6);assertNull(b.pick());
        b.down=new Channel(5,.12,6);assertNull(b.pick());
        b.down=new Channel(4,.85,5);assertNull(b.pick());
        b.down=new Channel(7,.9,6);assertNull(b.pick());
        b.down=new Channel(6,.01,9);assertNotNull(b.pick());
        b.down=null;assertNull(b.pick());
        b.up=null;assertNull(b.pick());assertTrue(b.tried.isEmpty());
    }

    @Test void noProvinceOnlySignalOrDeepOrSubmergedSource() {
        var b=new Bed();
        b.d=null;assertNull(b.pick());assertEquals(0,b.columns);
        b.d=pod(Type.SCHIST_GARNET,-24,81,37);assertNull(b.pick());assertEquals(0,b.columns);
        b.d=pod(Type.SERPENTINE_JADE,-24,40,37);assertNull(b.pick());
        b.d=pod(Type.SERPENTINE_JADE,-24,81,37);
        b.rock=Province.CRATON;assertNull(b.pick());assertEquals(0,b.columns);
        b.rock=Province.ULTRAMAFIC;
        b.bank=sample(96,97,97,.5,DRY);assertNull(b.pick());
        b.bank=sample(96,DRY,82,3.01,DRY);assertNull(b.pick());
        b.bank=sample(96,DRY,80,2,DRY);assertNull(b.pick());
        b.bank=sample(96,DRY,82,2,DRY);assertNotNull(b.pick());
    }

    @Test void requiresARealOreVoxelRatherThanSerpentiniteAlone() {
        var b=new Bed();
        for(int seed=0;seed<64;seed++) {
            var d=new Deposit(Type.SERPENTINE_JADE,seed,-23.5,8.5,81.5,.4,.4,.4,0,0,0,0,0,false,false,Province.ULTRAMAFIC);
            if(d.part(-24,81,8)!=Deposits.Part.GANGUE) continue;
            b.d=d;assertNull(b.pick());assertTrue(b.tried.isEmpty());return;
        }
        fail("missing gangue control");
    }

    @Test void noLakesFallsSeaDryChannelsOrMismatchedWaterline() {
        var b=new Bed();
        for(var s:new Sample[]{sample(80,81,63,.7,DRY),sample(80,81,78,.7,DRY),
                sample(80,DRY,81,.6,DRY),sample(80,81,81,1.4,DRY),sample(80,81,81,.6,85),
                sample(80,82,82,.6,DRY)}) {
            b.bed=s;assertNull(b.pick());
        }
    }

    @Test void preserveOtherSedimentsFluidAndExistingCover() {
        var b=new Bed();
        for(var block:new net.minecraft.world.level.block.Block[]{Blocks.SAND,Blocks.CLAY,Blocks.SUSPICIOUS_GRAVEL,Blocks.STONE}) {
            b.floor=block.defaultBlockState();assertNull(b.pick());
        }
        b.floor=Blocks.COBBLESTONE.defaultBlockState();assertNotNull(b.pick());
        b.sky=Blocks.WATER.defaultBlockState();assertNull(b.pick());
        b.sky=Blocks.ICE.defaultBlockState();assertNull(b.pick());
        b.sky=Blocks.AIR.defaultBlockState();
        b.water=Blocks.SEAGRASS.defaultBlockState();assertNull(b.pick());
        b.water=Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL,1);assertNull(b.pick());
        b.water=Blocks.AIR.defaultBlockState();assertNull(b.pick());
    }

    @Test void thinsThenStopsEvenOnTheSameChannel() {
        var b=new Bed();
        b.d=pod(Type.SERPENTINE_JADE,-90,81,37);
        assertEquals(1,b.pick().pieces());
        b.d=pod(Type.SERPENTINE_JADE,-135,81,37);
        assertNull(b.pick());
        b.d=pod(Type.SERPENTINE_JADE,-500,81,37);
        assertNull(b.pick());assertEquals(0,b.columns);
    }

    @Test void anchorRepeatsAcrossWrappedSeamButBoundedEdgesNeverClamp() {
        var b=new Bed();
        b.d=null;b.minX=-2048;
        b.anchor=pod(Type.SERPENTINE_JADE,2024,81,37);
        b.config=new PlanetConfig(4096,64,16,.7,1,.45,63,Topology.BOUNDED,true);
        assertNull(b.pick());assertEquals(-1,face(b.config,-2049,0));
        b.config=new PlanetConfig(4096,64,16,.7,1,.45,63,Topology.WRAPPED,true);
        var here=b.pick();assertNotNull(here);
        b.minX+=4096;
        assertEquals(new Landing(here.x()+4096,here.y(),here.z(),here.pieces()),b.pick());
    }

    @Test void silentPerPlayerFieldNoteExplainsTheTrail() throws IOException {
        var root=Path.of("src/main/resources");
        var note=JsonParser.parseString(Files.readString(root.resolve(
                "data/realistic_worldgen/advancement/prospecting/jade_float.json"))).getAsJsonObject();
        assertEquals("realistic_worldgen:prospecting/float",note.get("parent").getAsString());
        assertEquals("minecraft:impossible",note.getAsJsonObject("criteria").getAsJsonObject("collected_float").get("trigger").getAsString());
        var display=note.getAsJsonObject("display");
        assertFalse(display.get("show_toast").getAsBoolean());assertFalse(display.get("announce_to_chat").getAsBoolean());
        var lang=JsonParser.parseString(Files.readString(root.resolve("assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        for(String key:new String[]{"title","description"}) assertTrue(lang.has(display.getAsJsonObject(key).get("translate").getAsString()));
        var hint=lang.get("message.realistic_worldgen.hand_lens.jade_float").getAsString();
        assertTrue(hint.contains("upstream")&&hint.contains("serpentinite"));
    }
}
