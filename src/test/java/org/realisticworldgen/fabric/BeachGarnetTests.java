package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposits;
import org.realisticworldgen.planet.PlacerHost;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.Sands;
import org.realisticworldgen.planet.Sediment;
import org.realisticworldgen.planet.Shores;

import static org.junit.jupiter.api.Assertions.*;

class BeachGarnetTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void small847RequiresBothTheRightShoreAndTheGarnetSource() {
        var m=new PlanetModel(847,PlanetConfig.Size.SMALL.config());
        var deposits=Deposits.of(m);
        BeachPebbleTests.coast(m);
        var body=deposits.inCell(Deposits.Ore.GARNET,51753).stream()
                .filter(b->b.type==Deposits.Type.SCHIST_GARNET).findFirst().orElseThrow();
        assertEquals(51496,m.drainage.downstream(51753));
        assertEquals(51495,m.drainage.downstream(51496));
        assertEquals(51238,m.drainage.downstream(51495));
        assertTrue(BeachGarnet.feeds(m,body,51238));
        assertEquals(51238,BeachGarnet.pocket(m,-5745,61,4637));
        assertEquals(51238,BeachGarnet.pocket(m,-5745,61,4638));
        assertEquals(-1,BeachGarnet.pocket(m,-5745,62,4637),"a raised floor under the same waves");
        assertEquals(-1,BeachGarnet.pocket(m,-5760,61,4762),"volcanic sediment");
        assertEquals(-1,BeachGarnet.pocket(m,-4900,79,4374),"inland tin bed");
        matchedShallows(m);
        var other=m.column(-5872,4064);
        assertTrue(Shores.sea(other,63));
        assertEquals(Sediment.SAND,Shores.sediment(m,-5872,4064,other));
        assertFalse(BeachGarnet.feeds(m,body,m.grid.cellAt(-5872,4064)));
        assertEquals(-1,BeachGarnet.pocket(m,-5872,62,4064),"unfed sand in one block of sea water");
    }

    // Equal depth and identical sand. Restrict the private effect to a fresh, tested wash.
    static void matchedShallows(PlanetModel m) {
        assertEquals(-1,quietSand(m,-5872,4064));
        int first=quietSand(m,-5728,4620);
        int adjacent=quietSand(m,-5730,4628);
        assertEquals(51238,first);
        assertEquals(first,adjacent);
        var stock=new GoldPanSavedData();
        var wash=BeachGarnet.claim(stock,m.seed,first,false);
        assertTrue(GoldPanning.showGarnetWash(wash,false,false));
        assertFalse(GoldPanning.showGarnetWash(wash,true,false));
        assertFalse(GoldPanning.showGarnetWash(wash,false,true));
        var loaded=GoldPanSavedData.CODEC.parse(NbtOps.INSTANCE,save(stock)).getOrThrow();
        var repeat=BeachGarnet.claim(loaded,m.seed,adjacent,false);
        assertEquals(BeachGarnet.Wash.WORKED,repeat);
        assertFalse(GoldPanning.showGarnetWash(repeat,false,false));
        assertTrue(loaded.rows().isEmpty());
    }

    private static int quietSand(PlanetModel m,int x,int z) {
        var s=m.column(x,z);
        assertEquals(62,s.top(63));
        assertEquals(63,s.water());
        assertEquals(Sediment.SAND,Shores.sediment(m,x,z,s));
        assertEquals(Sands.Kind.TAN,GroundCover.sand(Sands.of(m),63,x,z,s));
        var bed=StreamGarnet.bed(RiverGold.of(m),x,62,z,PlacerHost.SAND);
        assertNull(bed.gold());
        assertNull(bed.site());
        return BeachGarnet.pocket(m,x,62,z);
    }

    private static CompoundTag save(GoldPanSavedData data) {
        return GoldPanSavedData.CODEC.encodeStart(NbtOps.INSTANCE,data).getOrThrow().asCompound().orElseThrow();
    }

    @Test void oneClaimSurvivesOldSaveUpgradeAndRiverStockRecovery() {
        var old=new GoldPanSavedData();
        old.stock().pan(12,-3,45);
        old.touch(45);
        var legacy=save(old);
        assertFalse(legacy.contains("garnet_beaches"));
        var data=GoldPanSavedData.CODEC.parse(NbtOps.INSTANCE,legacy).getOrThrow();
        assertFalse(data.takeBeachGarnet(-1));
        assertTrue(data.takeBeachGarnet(51238));
        assertTrue(data.isDirty());
        assertFalse(data.takeBeachGarnet(51238));
        assertEquals(old.rows(),data.rows());
        data.touch(1_000_000_000L);
        var reloaded=GoldPanSavedData.CODEC.parse(NbtOps.INSTANCE,save(data)).getOrThrow();
        assertTrue(reloaded.rows().isEmpty());
        assertFalse(reloaded.takeBeachGarnet(51238));
        assertTrue(reloaded.takeBeachGarnet(51239));
    }

    @Test void spentWashGivesNothingAndFeedbackIsDistinctFromPyrope() throws Exception {
        assertTrue(BeachGarnet.Wash.WORKED.find().isEmpty());
        assertEquals(BeachGarnet.KEY+"find",((TranslatableContents)BeachGarnet.Wash.FRESH.line().getContents()).getKey());
        assertEquals(BeachGarnet.KEY+"worked",((TranslatableContents)BeachGarnet.Wash.WORKED.line().getContents()).getKey());
        var lang=JsonParser.parseString(Files.readString(Path.of(
                "src/main/resources/assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        // Both the productive shore and ordinary shallow sand use the same tan sand block.
        for(String key:List.of("find","worked")) {
            var line=lang.get(BeachGarnet.KEY+key).getAsString();
            assertFalse(line.matches("(?i).*wine[- ]red (?:beach )?sand\\b.*"),line);
        }
    }
}
