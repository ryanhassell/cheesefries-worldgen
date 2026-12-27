package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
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
import org.realisticworldgen.planet.PanStock;
import org.realisticworldgen.planet.PlacerHost;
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

    static RiverFlowSample flow(double dx,double dz) {return flow(BED,dx,dz);}

    static RiverFlowSample flow(BlockPos bed,double dx,double dz) {
        var rows=new RiverCurrents.Flow[256];
        int i=(bed.getZ()&15)*16+(bed.getX()&15);
        rows[i]=new RiverCurrents.Flow(9,7,.3,dx,dz,.2,0,-1,.08,bed.getY()+1,bed.getY()+2);
        return RiverFlowChunk.of(bed.getX()>>4,bed.getZ()>>4,5,rows).sample(i,1);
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

    @Test void actualRedGrainsGiveLocalUpstreamWithoutSpendingAnotherPan() {
        var compass=new ItemStack(Items.COMPASS);
        var before=compass.copy();
        var gravel=new StreamGarnetTests.Gravel(); // Throws if anything asks about diamonds.
        var bed=BED.atY(80);
        var sample=StreamGarnet.bed(gravel,bed.getX(),bed.getY(),bed.getZ(),PlacerHost.COARSE);
        double grade=StreamGarnet.grade(sample,PlacerHost.COARSE,cell->cell==7?1:0);
        assertTrue(grade>0);
        String[] up={"north","north-east","east","south-east","south","south-west","west","north-west"};
        for(int i=0;i<up.length;i++) {
            var stock=new PanStock();
            var draw=StreamGarnet.draw(stock,sample.gold(),PlacerHost.COARSE,grade,
                    bed.getX(),bed.getZ(),100,.99,i%2==0?.6:.95);
            assertEquals(i%2==0?StreamGarnet.Sign.TRACE:StreamGarnet.Sign.GEM,draw.sign());
            double angle=i*Math.PI/4;
            var water=flow(bed,-Math.sin(angle),Math.cos(angle));
            var calls=new AtomicInteger();
            int depth=1+i%2;
            var line=RiverBearings.pyrope(draw.sign(),compass,true,bed,n->n<=depth,
                    ()->{calls.incrementAndGet();return water;},Component.translatable(draw.sign().key()));
            assertEquals(Component.translatable(draw.sign().key()+".upstream",
                    Component.translatable(SalmonReading.KEY+up[i])),line);
            assertEquals(1,calls.get());
            assertEquals(5,stock.size());
            assertEquals(.70,stock.stock(bed.getX(),bed.getZ(),100),1e-6);
            assertTrue(ItemStack.matches(before,compass));
        }
    }

    @Test void noPyropeShortcutFromBareGravelADepletedReachOrTheWrongKit() {
        var compass=new ItemStack(Items.COMPASS);
        var stock=new PanStock();
        var blank=StreamGarnet.draw(stock,null,PlacerHost.COARSE,0,0,0,100,.99,.999);
        assertEquals(StreamGarnet.Sign.NONE,blank.sign());
        assertEquals(0,stock.size());
        for(var sign:List.of(blank.sign(),StreamGarnet.Sign.SPENT)) {
            var line=sign==StreamGarnet.Sign.SPENT?Component.translatable(sign.key()):Component.empty();
            assertSame(line,RiverBearings.pyrope(sign,compass,true,BED,n->fail(),()->fail(),line));
        }
        var gem=StreamGarnet.Sign.GEM;
        var ordinary=Component.translatable(gem.key());
        assertSame(ordinary,RiverBearings.pyrope(gem,compass,false,BED,n->fail(),()->fail(),ordinary));
        for(var off:List.of(ItemStack.EMPTY,new ItemStack(Items.FILLED_MAP)))
            assertSame(ordinary,RiverBearings.pyrope(gem,off,true,BED,n->fail(),()->fail(),ordinary));
        for(int depth:new int[]{0,3})
            assertSame(ordinary,RiverBearings.pyrope(gem,compass,true,BED,n->n<=depth,()->fail(),ordinary));
        assertSame(ordinary,RiverBearings.pyrope(gem,compass,true,BED,n->n==1,()->null,ordinary));
        for(var pos:List.of(BED.below(),BED.above(),BED.above(2)))
            assertSame(ordinary,RiverBearings.pyrope(gem,compass,true,pos,n->n<=2,()->flow(1,0),ordinary));
        var still=new RiverFlowSample(5,1,0,.08F,1,0,0,-1,0,0,64,65);
        assertSame(ordinary,RiverBearings.pyrope(gem,compass,true,BED,n->n==1,()->still,ordinary));
    }

    @Test void panningTeachesTheCompassAndNamesBothOutcomes() throws Exception {
        var file=Path.of("src/main/resources/assets/realistic_worldgen/lang/en_us.json");
        var lang=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        for(var key:List.of("advancements.realistic_worldgen.field_notes.riverbed.description","guide.realistic_worldgen.field.garnet"))
            assertTrue(lang.get(key).getAsString().contains("compass offhand"));
        for(var sign:List.of(StreamGarnet.Sign.TRACE,StreamGarnet.Sign.GEM))
            assertTrue(lang.get(sign.key()+".upstream").getAsString().contains("Upstream %s"));
    }
}
