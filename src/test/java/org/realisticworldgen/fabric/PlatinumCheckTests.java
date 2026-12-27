package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.PlatinumCheck.*;
import static org.realisticworldgen.planet.PlacerHost.*;

class PlatinumCheckTests {
    @BeforeAll static void setup() {ProspectorTests.setup();}
    static ItemStack blank() {return new ItemStack(Items.COMPASS);}
    static StreamGarnet.Bed bed(int reach) {
        var in=new StreamGarnetTests.Gravel();
        in.branch=reach;
        return StreamGarnet.bed(in,2,80,4,COARSE);
    }
    static String test(ItemStack pan,int reach,int x,double grade) {
        return sample(pan,new BlockPos(x,80,-4),bed(reach),COARSE,true,grade,1);
    }

    @Test void checkingResidueNeverLeavesAReadableResultOnThePan() {
        var pan=blank();
        var baseline=new ArrayList<Component>();
        for(int i=0;i<3;i++) baseline.add(Component.empty());
        var idle=new ArrayList<>(baseline);
        tooltip(pan,idle);
        for(double grade:new double[]{1,0}) for(int x=-32;x<=-16;x+=8) {
            var expected=x==-32?"one":x==-24?"two":grade>0?"dust":"clear";
            assertEquals(expected,test(pan,7,x,grade));
            assertEquals(expected,status(pan));
            var lines=new ArrayList<>(baseline);
            tooltip(pan,lines);
            assertEquals(idle,lines);
        }
    }

    @Test void twoSamplesCannotRevealSupplyAndTheThirdStaysLocal() {
        var empty=blank();var supplied=blank();
        assertEquals("idle",status(empty));
        for(int x:new int[]{-32,-24}) {
            assertEquals(test(empty,7,x,0),test(supplied,7,x,1));
            assertTrue(ItemStack.matches(empty,supplied));
        }
        assertEquals("two",status(empty));
        assertEquals("clear",test(empty,7,-16,0));
        assertEquals("dust",test(supplied,7,-16,.0001));
        for(var pan:List.of(empty,supplied)) {
            assertNull(pending(data(pan)));
            assertFalse(data(pan).contains("first")||data(pan).contains("second")||data(pan).contains("reach"));
            assertEquals("one",test(pan,7,-8,0));
        }
    }

    @Test void independentPocketsAndSameFeedingReachAreMandatory() {
        var pan=blank();
        assertEquals("one",test(pan,7,0,0));
        var original=pan.copy();
        for(int x:new int[]{0,1,7,-7}) assertEquals("repeat",test(pan,7,x,0));
        assertTrue(ItemStack.matches(original,pan));
        assertEquals("two",test(pan,7,8,0));
        for(int x:new int[]{0,3,7,8,12,15}) assertEquals("repeat",test(pan,7,x,0));
        assertEquals("restart",test(pan,8,16,1));
        assertEquals("one",status(pan));
        assertEquals(8,pending(data(pan)).reach());
        assertEquals("two",test(pan,8,208,1));
        assertEquals("restart",test(pan,8,220,1));
        assertEquals("restart",test(pan,8,Integer.MAX_VALUE,1));
        assertEquals("restart",test(pan,8,Integer.MIN_VALUE,1));
        assertEquals(-1,separation(PanStock.key(5,6),PanStock.key(0,0)));
        assertEquals(0,separation(PanStock.key(5,7),PanStock.key(0,0)));
    }

    @Test void unsuitableOrDepletedSitesNeverSupplyNegativeEvidence() {
        var pan=blank();
        test(pan,7,-92,0);
        var saved=pan.copy();
        var pos=new BlockPos(8,80,4);
        for(var h:List.of(SAND,FINE,COARSE))
            assertEquals("sediment",sample(pan,pos,bed(7),h,false,0,1));
        var bad=new StreamGarnetTests.Gravel();
        bad.bend=.5;
        assertEquals("outside",sample(pan,pos,StreamGarnet.bed(bad,8,80,4,COARSE),COARSE,true,0,1));
        bad.bend=0;bad.boulder=true;
        assertEquals("shelter",sample(pan,pos,StreamGarnet.bed(bad,8,80,4,COARSE),COARSE,true,0,1));
        bad.boulder=false;bad.water=80;
        assertEquals("shelter",sample(pan,pos,StreamGarnet.bed(bad,8,80,4,COARSE),COARSE,true,0,1));
        assertEquals("shelter",sample(pan,pos,bed(-1),BLACK_SAND,false,0,1));
        for(double grade:new double[]{-.1,1.01,Double.NaN})
            assertEquals("shelter",sample(pan,pos,bed(7),BLACK_SAND,false,grade,1));
        assertEquals("worked",sample(pan,pos,bed(7),BLACK_SAND,false,0,Math.nextDown(PanYield.PANNED_OUT_STOCK)));
        assertTrue(ItemStack.matches(saved,pan));
        assertEquals("two",sample(pan,pos,bed(7),BLACK_SAND,false,0,PanYield.PANNED_OUT_STOCK));
    }

    @Test void unrelatedDataSurvivesAndInvalidComparisonsCannotComplete() {
        var pan=blank();
        CustomData.update(DataComponents.CUSTOM_DATA,pan,t->t.putString("crew","river"));
        var bad=new CompoundTag();
        bad.putInt("reach",7);
        bad.putLong("first",PanStock.key(0,0));
        bad.putLong("second",PanStock.key(0,4));
        CustomData.update(DataComponents.CUSTOM_DATA,pan,t->t.put(TAG,bad));
        assertEquals("idle",status(pan));
        assertEquals("one",test(pan,7,50,0));
        finish(pan,"grains");
        assertEquals("grains",status(pan));
        assertEquals("river",pan.get(DataComponents.CUSTOM_DATA).copyTag().getStringOr("crew",""));
        assertNull(FieldSurvey.read(pan));
    }

    @Test void allOutcomesAreTranslated() throws Exception {
        var lang=JsonParser.parseString(Files.readString(Path.of("src/main/resources/assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        for(String key:List.of("how","one","two","repeat","restart","clear","dust","outside","worked","sediment","shelter",
                "tip.one","tip.two","tip.grains","tip.clear","tip.dust")) assertTrue(lang.has(KEY+key),key);
    }
}
