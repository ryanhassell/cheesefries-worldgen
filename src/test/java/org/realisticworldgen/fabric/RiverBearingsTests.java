package org.realisticworldgen.fabric;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.RiverCurrents;
import org.realisticworldgen.planet.RiverFlowChunk;
import org.realisticworldgen.planet.RiverFlowSample;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.FieldSurvey.*;

class RiverBearingsTests {
    static final BlockPos BED=new BlockPos(-24,63,13);
    static final Sample FINE=new Sample(Clue.PAN_GOLD,-24,13,Grain.FINE);
    static final Notes ONE=new Notes(FINE,null);
    @BeforeAll static void setup() {ProspectorTests.setup();}

    static RiverFlowSample flow(double dx,double dz) {
        var rows=new RiverCurrents.Flow[256];
        int i=(BED.getZ()&15)*16+(BED.getX()&15);
        rows[i]=new RiverCurrents.Flow(9,7,.3,dx,dz,.2,0,-1,.08,64,65);
        return RiverFlowChunk.of(-2,0,5,rows).sample(i,1);
    }
    static TranslatableContents message(Component line,String key) {
        var t=assertInstanceOf(TranslatableContents.class,line.getContents());
        assertEquals(RiverBearings.KEY+key,t.getKey());
        return t;
    }
    static String arg(TranslatableContents t,int index) {
        var c=assertInstanceOf(Component.class,t.getArgs()[index]);
        return assertInstanceOf(TranslatableContents.class,c.getContents()).getKey();
    }
    static Component read(Notes notes,BlockPos at) {
        return RiverBearings.read(notes,at,n->n<=2,()->flow(0,1));
    }

    @Test void compassIsDeliberateAndNeverTakesTheCrouchedAction() {
        var compass=new ItemStack(Items.COMPASS);
        assertTrue(RiverBearings.equipped(InteractionHand.MAIN_HAND,compass,false,false));
        assertFalse(RiverBearings.equipped(InteractionHand.MAIN_HAND,compass,true,false));
        assertFalse(RiverBearings.equipped(InteractionHand.MAIN_HAND,compass,false,true));
        assertFalse(RiverBearings.equipped(InteractionHand.OFF_HAND,compass,false,false));
        assertFalse(RiverBearings.equipped(InteractionHand.MAIN_HAND,ItemStack.EMPTY,false,false));
        assertFalse(RiverBearings.equipped(InteractionHand.MAIN_HAND,new ItemStack(Items.FILLED_MAP),false,false));
    }

    @Test void currentAndRememberedBarAreIndependentBearings() {
        String[] up={"north","north-east","east","south-east","south","south-west","west","north-west"};
        for(int i=0;i<8;i++) {
            double angle=i*Math.PI/4;
            var current=flow(-Math.sin(angle),Math.cos(angle));
            var line=message(RiverBearings.read(ONE,BED.east(8),n->n==1,()->current),"compare");
            assertEquals(SalmonReading.KEY+up[i],arg(line,0));
            assertEquals(SalmonReading.KEY+"west",arg(line,1));
        }
    }

    @Test void realSurveySpacingAndCoarserAnchorInEitherOrder() {
        message(read(ONE,BED),"move");
        message(read(ONE,BED.east(7)),"move");
        message(read(ONE,BED.east(8)),"compare");
        message(read(ONE,BED.east(192)),"compare");
        message(read(ONE,BED.east(192).south()),"far");
        var coarse=new Sample(Clue.PAN_GOLD,0,13,Grain.COARSE);
        for(var pair:List.of(new Notes(FINE,coarse),new Notes(coarse,FINE))) {
            var line=message(read(pair,BED),"coarser");
            assertEquals(SalmonReading.KEY+"east",arg(line,1));
            assertEquals(RiverBearings.KEY+"bank.gold",arg(message(read(pair,BED.east(24)),"bank"),1));
        }
        message(read(new Notes(FINE,new Sample(Clue.PAN_GOLD,0,13,Grain.FINE)),BED),"latest");
    }

    @Test void onlyRecordedRiverEvidenceCanSuggestABank() {
        for(var clue:Clue.values()) {
            var sample=new Sample(clue,BED);
            var single=new Notes(sample,null);
            assertEquals(clue.kind==Kind.PAN,RiverBearings.active(single),clue.id());
            if(clue.kind!=Kind.PAN) continue;
            var pair=new Notes(new Sample(clue,BED.east(12)),sample);
            var local=message(read(pair,BED),"bank");
            assertEquals(RiverBearings.KEY+"bank."+clue.ore.id(),arg(local,1));
            message(read(pair,BED.east(12)),"latest");
        }
        assertFalse(RiverBearings.active(null));
        assertFalse(RiverBearings.active(new Notes(FINE,new Sample(Clue.FLAKY,BED.west(4)))));
        assertFalse(RiverBearings.active(new Notes(new Sample(Clue.GOLD,BED.west(4)),FINE)));
    }

    @Test void noSignalForStillDryRaisedDeepOrUnloadedWater() {
        for(var depth:List.of(0,3,200))
            message(RiverBearings.read(ONE,BED,n->n<=depth,()->fail("unneeded current read")),"depth");
        message(RiverBearings.read(ONE,BED.south(193),n->fail("far water"),()->fail("far current")),"far");
        message(RiverBearings.read(ONE,BED,n->n==1,()->null),"quiet");
        message(read(ONE,BED.above(2)),"quiet");
        message(read(ONE,BED.below()),"quiet");
        message(read(ONE,BED.above()),"quiet");
        for(float speed:new float[]{0,.001F,Float.NaN}) {
            var slow=new RiverFlowSample(5,1,0,.08F,1,speed,0,-1,0,0,64,65);
            message(RiverBearings.read(ONE,BED,n->n==1,()->slow),"quiet");
        }
        var calls=new AtomicInteger();
        var cells=new AtomicInteger();
        var line=RiverBearings.read(ONE,BED,n->{cells.incrementAndGet();return n<=2;},
                ()->{calls.incrementAndGet();return flow(0,-1);});
        message(line,"move");
        assertEquals(3,cells.get());
        assertEquals(1,calls.get());
    }
}
