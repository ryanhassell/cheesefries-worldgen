package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootTable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PanYield;
import org.realisticworldgen.planet.PlacerTier;
import org.realisticworldgen.planet.RiverCurrents.Flow;
import org.realisticworldgen.planet.RiverFlowSample;
import static org.junit.jupiter.api.Assertions.*;

class OchreStreamsTests {
    static final int X=-112,Z=-104,Y=96;
    static final Component NONE=Component.literal("No colour");

    @BeforeAll static void setup() {ProspectorTests.setup();}

    static Flow east(int x,int z) {
        return new Flow(4,4,(x-X)/16.,1,0,0,0,-1,.04,Y+1,Y+2);
    }

    static final class Reach implements DepositBlocks.Store {
        final OchreStreams rust=new OchreStreams();
        final BlockState[] sand=new BlockState[256];
        BlockState ore=Blocks.IRON_ORE.defaultBlockState();
        int changes,reads,flows;
        int dry=-1;
        Reach() {java.util.Arrays.fill(sand,Blocks.SAND.defaultBlockState());}
        int index(int x,int z) {
            assertTrue(x>=X&&x<X+16&&z>=Z-8&&z<Z+8,"outside own chunk");
            return x-X+(z-Z+8)*16;
        }
        public BlockState get(int x,int y,int z) {
            int i=index(x,z);reads++;
            if(y>Y) return (y<=Y+2&&x-X!=dry?Blocks.WATER:Blocks.AIR).defaultBlockState();
            return y==Y?sand[i]:y==Y-5?ore:Blocks.STONE.defaultBlockState();
        }
        public void set(int x,int y,int z,BlockState value) {
            int i=index(x,z);
            assertEquals(Y,y);assertTrue(sand[i].is(Blocks.SAND));assertTrue(value.is(Blocks.RED_SAND));
            sand[i]=value;changes++;
        }
        public void brushable(int x,int y,int z,long seed,ResourceKey<LootTable> key) {fail("loot");}
        void source() {rust.remember(index(X,Z),5,ore);}
        int paint(OchreStreams.Current flow) {
            int count=rust.paint(X,Z-8,(x,z)->Y,this,(x,z)->{index(x,z);flows++;return flow.at(x,z);});
            assertEquals(count,changes);
            return count;
        }
    }

    @Test void noSourceDeepDryOrReplacedNeedsNoCurrentLookup() {
        var r=new Reach();
        assertEquals(0,r.paint((x,z)->fail()));
        r.rust.remember(128,OchreStreams.DEPTH+1,r.ore);
        assertEquals(0,r.paint((x,z)->fail()));assertEquals(0,r.reads);
        r.source();r.dry=0;
        assertEquals(0,r.paint((x,z)->fail()));
        r.dry=-1;r.ore=Blocks.STONE.defaultBlockState();
        assertEquals(0,r.paint((x,z)->fail()));
    }

    @Test void downstreamOnlyAndNoCrossingADryBreakOrTributary() {
        var r=new Reach();r.source();
        assertEquals(15,r.paint(OchreStreamsTests::east));
        assertTrue(r.get(X,Y,Z).is(Blocks.SAND));
        assertTrue(r.get(X+15,Y,Z).is(Blocks.RED_SAND));
        assertTrue(r.get(X+15,Y,Z+1).is(Blocks.SAND));
        assertTrue(r.get(X,Y-5,Z).is(Blocks.IRON_ORE));
        var dry=new Reach();dry.source();dry.dry=5;
        assertEquals(4,dry.paint(OchreStreamsTests::east));
        var fork=new Reach();fork.source();
        assertEquals(3,fork.paint((x,z)->x<X+4?east(x,z):new Flow(8,4,.6,1,0,0,0,-1,.04,Y+1,Y+2)));
        var reverse=new Reach();reverse.source();
        assertEquals(0,reverse.paint((x,z)->east(X+15-(x-X),z)));
        var still=new Reach();still.source();
        assertEquals(0,still.paint((x,z)->Flow.NONE));
    }

    @Test void contrastMustSurviveAndTheCurrentMustAdvance() {
        var r=new Reach();r.source();
        java.util.Arrays.fill(r.sand,Blocks.GRAVEL.defaultBlockState());
        r.sand[129]=r.sand[130]=Blocks.SAND.defaultBlockState();
        assertEquals(0,r.paint(OchreStreamsTests::east));
        assertTrue(r.sand[129].is(Blocks.SAND)&&r.sand[130].is(Blocks.SAND));
        var plateau=new Reach();plateau.source();
        assertEquals(0,plateau.paint((x,z)->east(X,Z)));
    }

    @Test void aBendCanTurnButNeverCutAcrossADryCorner() {
        var bend=new Reach();bend.source();
        assertEquals(12,bend.paint((x,z)->new Flow(4,4,(x-X+z-Z)/16.,x<X+3?1:.3,x<X+3?0:1,0,0,-1,.04,Y+1,Y+2)));
        assertTrue(bend.get(X+3,Y,Z).is(Blocks.RED_SAND));
        assertTrue(bend.get(X+3,Y,Z+1).is(Blocks.RED_SAND));
        var diagonal=new Reach();diagonal.source();diagonal.dry=1;
        assertEquals(0,diagonal.paint((x,z)->new Flow(4,4,(x-X+z-Z)/32.,.7,.7,0,0,-1,.04,Y+1,Y+2)));
    }

    @Test void protectSedimentsAndBoundFailedSearches() {
        var r=new Reach();r.source();
        for(int i=0;i<16;i++) r.sand[128+i]=java.util.List.of(Blocks.GRAVEL,Blocks.SUSPICIOUS_GRAVEL,
                Blocks.RED_SAND,Blocks.CLAY).get(i%4).defaultBlockState();
        var before=r.sand.clone();
        assertEquals(0,r.paint(OchreStreamsTests::east));assertArrayEquals(before,r.sand);
        var thick=new Reach();
        for(int i=0;i<256;i++) thick.rust.remember(i,5,thick.ore);
        java.util.Arrays.fill(thick.sand,Blocks.GRAVEL.defaultBlockState());
        assertEquals(0,thick.paint(OchreStreamsTests::east));
        assertTrue(thick.flows<=OchreStreams.TRIES*(OchreStreams.STEPS+1));
    }

    @Test void onlyQuietPansCanReadAnOrangeBed() {
        var red=Blocks.RED_SAND.defaultBlockState();
        var empty=new PanYield.Pan(0,PanYield.Colour.NONE,false,null);
        assertTrue(OchreStreams.eligible(red,empty));
        assertFalse(OchreStreams.eligible(Blocks.SAND.defaultBlockState(),empty));
        assertFalse(OchreStreams.eligible(red,new PanYield.Pan(0,PanYield.Colour.NONE,true,null)));
        assertFalse(OchreStreams.eligible(red,new PanYield.Pan(0,PanYield.Colour.NONE,false,PlacerTier.LEAN)));
        assertFalse(OchreStreams.eligible(red,new PanYield.Pan(0,PanYield.Colour.TRACE,false,null)));
    }

    @Test void onlyVisibleContrastAndRealCurrentProduceAdvice() {
        var r=new Reach();var at=new BlockPos(X+1,Y,Z);
        r.sand[129]=Blocks.RED_SAND.defaultBlockState();
        assertSame(NONE,OchreStreams.read(at,r::get,()->fail(),NONE));
        r.sand[130]=Blocks.RED_SAND.defaultBlockState();
        assertSame(NONE,OchreStreams.read(at,r::get,()->null,NONE));
        assertSame(NONE,OchreStreams.read(at,r::get,
                ()->new RiverFlowSample(1,1,0,.04f,1,.04f,1,-1,0,0,Y+2,Y+3),NONE));
        r.reads=0;
        var line=OchreStreams.read(at,r::get,
                ()->new RiverFlowSample(1,1,0,.04f,1,.04f,1,-1,0,0,Y+1,Y+2),NONE);
        assertTrue(line.toString().contains(SalmonReading.KEY+"west"));
        assertTrue(r.reads<=10);
        java.util.Arrays.fill(r.sand,Blocks.RED_SAND.defaultBlockState());
        assertSame(NONE,OchreStreams.read(new BlockPos(X,Y,Z),r::get,()->fail(),NONE));
    }
}
