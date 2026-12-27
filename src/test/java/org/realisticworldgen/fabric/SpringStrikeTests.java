package org.realisticworldgen.fabric;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposits.Ore;
import org.realisticworldgen.planet.Geology.Province;
import org.realisticworldgen.planet.GeyserBasins;
import org.realisticworldgen.planet.GeyserBasins.AxisSource;
import org.realisticworldgen.planet.SteamCaves;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.FieldSurvey.*;

class SpringStrikeTests {
    private static final BlockPos SITE=new BlockPos(-40,80,17);

    @BeforeAll static void setup() {
        ProspectorTests.setup();
        for(var item:List.of(Items.GOLD_NUGGET,Items.RAW_IRON)) {
            var holder=item.builtInRegistryHolder();
            if(!holder.areComponentsBound()) holder.bindComponents(DataComponents.COMMON_ITEM_COMPONENTS);
        }
    }

    private static TranslatableContents message(Component line,String key) {
        var t=assertInstanceOf(TranslatableContents.class,line.getContents());
        assertEquals(key,t.getKey());
        return t;
    }

    private static TranslatableContents part(TranslatableContents line,int i,String key) {
        return message(assertInstanceOf(Component.class,line.getArgs()[i]),key);
    }

    private static Notes one(Clue clue,int dx,int dz) {
        return new Notes(new Sample(clue,SITE.getX()+dx,SITE.getZ()+dz),null);
    }

    private static TranslatableContents eastWest(Notes notes,Ore held,Province province,String advice) {
        var line=SpringStrike.read(AxisSource.FAULT,1,0,province,SITE,held,notes);
        var t=message(line,SpringStrike.KEY+"fault");
        part(t,0,SalmonReading.KEY+"east");
        part(t,1,SalmonReading.KEY+"west");
        return part(t,2,SpringStrike.KEY+advice);
    }

    @Test void readsActualAxisAndDoesNotPromoteBeddingToAFault() {
        var line=SpringStrike.read(AxisSource.BED,.71,-.71,Province.VOLCANIC,SITE,null,null);
        var t=message(line,SpringStrike.KEY+"bed");
        part(t,0,SalmonReading.KEY+"north-east");
        part(t,1,SalmonReading.KEY+"south-west");
        part(t,2,SpringStrike.KEY+"compare");
        eastWest(one(Clue.PAN_TIN,24,0),null,Province.VOLCANIC,"compare");
        eastWest(one(Clue.CALCITE,24,0),null,Province.VOLCANIC,"compare");
    }

    @Test void panComparisonUsesBothEndsAndRejectsOffAxisOrDistantEvidence() {
        var west=eastWest(one(Clue.BED_SILVER,-PAN_SPAN,0),null,Province.CINNABAR,"aligned");
        part(west,0,"map.realistic_worldgen.prospector.silver");
        part(west,1,SalmonReading.KEY+"west");
        var east=eastWest(one(Clue.PAN_GOLD,10,4),null,Province.VOLCANIC,"aligned");
        part(east,1,SalmonReading.KEY+"east");
        eastWest(one(Clue.PAN_GOLD,10,5),null,Province.VOLCANIC,"across");
        eastWest(one(Clue.PAN_SILVER,0,7),null,Province.VOLCANIC,"silver");
        eastWest(one(Clue.PAN_SILVER,0,8),null,Province.VOLCANIC,"across");
        eastWest(one(Clue.PAN_GOLD,PAN_SPAN,1),null,Province.VOLCANIC,"far");
        eastWest(new Notes(new Sample(Clue.GOLD,Integer.MAX_VALUE,17),null),null,Province.VOLCANIC,"far");
    }

    @Test void followsCoarserBarThenBankRustWithoutUsingUpTheSurvey() {
        var lens=new ItemStack(Items.COMPASS);
        var coarse=new Sample(Clue.PAN_GOLD,-80,17,Grain.COARSE);
        var fine=new Sample(Clue.PAN_GOLD,-40,47,Grain.FINE);
        FieldSurvey.record(lens,coarse);
        FieldSurvey.record(lens,fine);
        var before=lens.copy();
        var notes=FieldSurvey.read(lens);
        assertEquals(new Notes(coarse,fine),notes);
        assertEquals(coarse,SpringStrike.reference(notes));
        eastWest(notes,null,Province.CINNABAR,"aligned");
        var lines=new ArrayList<Component>(List.of(Component.empty(),Component.empty(),Component.empty(),Component.empty()));
        FieldSurvey.tooltip(lens,lines);
        message(lines.get(7),"tooltip.realistic_worldgen.spring_strike");
        assertTrue(ItemStack.matches(before,lens));
        var rust=new Sample(Clue.FLAKY,-40,57);
        FieldSurvey.record(lens,rust);
        assertEquals(new Notes(coarse,rust),FieldSurvey.read(lens));
        eastWest(FieldSurvey.read(lens),null,Province.VOLCANIC,"across");
        assertEquals(rust,SpringStrike.reference(new Notes(rust,new Sample(Clue.CALCITE,-42,57))));
    }

    @Test void heldSampleOverridesAnOldReadingAndHostSuitabilityStillMatters() {
        var silver=one(Clue.WIRY,0,24);
        var gold=new ItemStack(Items.GOLD_NUGGET);
        var before=gold.copy();
        assertEquals(Ore.GOLD,SpringStrike.metal(gold));
        assertNull(SpringStrike.metal(new ItemStack(Items.RAW_IRON)));
        assertNull(SpringStrike.metal(ItemStack.EMPTY));
        eastWest(silver,SpringStrike.metal(gold),Province.VOLCANIC,"gold");
        eastWest(silver,Ore.SILVER,Province.CINNABAR,"silver");
        eastWest(silver,Ore.GOLD,Province.CRATON,"country");
        eastWest(silver,null,Province.CRATON,"country");
        assertTrue(ItemStack.matches(before,gold));
    }

    @Test void invalidOrUnrelatedSitesGiveNoBearing() {
        assertTrue(SpringStrike.inside(1,80,80));
        assertFalse(SpringStrike.inside(1.001,80,80));
        assertFalse(SpringStrike.inside(.5,80,105));
        assertFalse(SpringStrike.inside(Double.NaN,80,80));
        for(double dx:new double[]{0,Double.NaN,Double.POSITIVE_INFINITY})
            message(SpringStrike.read(AxisSource.FAULT,dx,0,Province.VOLCANIC,SITE,null,null),SpringStrike.KEY+"loose");
        message(SpringStrike.read(null,1,0,Province.VOLCANIC,SITE,null,null),SpringStrike.KEY+"loose");
    }

    private static SteamCaves.Body feeder(int field,int vent,int fissure,double x,double z) {
        return new SteamCaves.Body(1,field,vent,fissure,null,.9,.9,110,x,z,1175.9,384.5,141,
                -1,0,41,6,1135.2,383.5,112,1125,106,373,1186,142,411,Set.of(),Set.of());
    }

    @Test void aSteamWallUsesOnlyItsOwnSpouterAndFissure() {
        var vent=new GeyserBasins.Geyser(0,1175.5,400.5,1,2,10,2,0,1,3,2,20,new double[0],List.of(),1);
        var pool=new GeyserBasins.Geyser(1,1170.5,399.5,1,0,10,2,3,1,3,2,20,new double[0],List.of(),2);
        var field=new GeyserBasins.Field(0,0,0,0,1170,400,.9,.9,null,.9,90,140,0,1,0,
                AxisSource.BED,139,List.of(),List.of(vent,pool),new int[0],1080,1260,310,490,9);
        var fields=List.of(field);
        var body=feeder(0,0,1,1175.5,400.5);
        assertSame(field,SpringStrike.source(body,fields));
        assertNull(SpringStrike.source(null,fields));
        assertNull(SpringStrike.source(body,List.of()));
        assertNull(SpringStrike.source(feeder(1,0,1,1175.5,400.5),fields));
        assertNull(SpringStrike.source(feeder(0,2,1,1175.5,400.5),fields));
        assertNull(SpringStrike.source(feeder(0,1,1,1170.5,399.5),fields));
        assertNull(SpringStrike.source(feeder(0,0,0,1175.5,400.5),fields));
        assertNull(SpringStrike.source(feeder(0,0,1,1176.5,400.5),fields));
        assertNull(SpringStrike.source(feeder(0,0,1,1175.5,401.5),fields));
    }

    @Test void steamReadingNamesItsReferenceAndKeepsTheSurfaceAdvice() throws Exception {
        var file=Path.of("src/main/resources/assets/realistic_worldgen/lang/en_us.json");
        var lang=com.google.gson.JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        var source=lang.get(SpringStrike.KEY+"source").getAsString();
        assertTrue(source.contains("vent")&&source.contains("%s"));
        assertTrue(lang.get("tooltip.realistic_worldgen.spring_strike").getAsString().contains("steam cave"));
    }
}
