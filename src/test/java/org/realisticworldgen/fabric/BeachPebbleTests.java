package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PanAction;
import org.realisticworldgen.planet.PlacerHost;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.Sands;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.BeachGarnet.Wash.*;

final class BeachPebbleTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    // Share the Small 847 model already built by BeachGarnetTests.
    static void coast(PlanetModel m) {
        var stock=new GoldPanSavedData();
        for(int[] p:new int[][]{{-2984,4472,50513},{-2928,4424,50514}}) {
            int x=p[0],z=p[1],y=62;
            assertEquals(Sands.Kind.PEBBLE,GroundCover.sand(Sands.of(m),63,x,z,m.column(x,z)));
            assertTrue(PanAction.check(true,false,1,true,false).ok());
            var bed=StreamGarnet.bed(RiverGold.of(m),x,y,z,PlacerHost.SAND);
            assertNull(bed.gold());
            assertNull(bed.site(),"no river trap or competing grain");
            int cell=BeachGarnet.pocket(m,x,y,z,true);
            assertEquals(p[2],cell);
            assertEquals(cell==50513?BANDED:CLEAR,BeachGarnet.claim(stock,m.seed,cell,true));
            assertEquals(-1,BeachGarnet.pocket(m,x,y-1,z,true),"wrong floor");
        }
        assertEquals(-1,BeachGarnet.pocket(m,-5745,61,4637,true),"ordinary garnet shore");
        assertEquals(-1,BeachGarnet.pocket(m,-3016,62,4488,true),"dry pebble berm");
        assertEquals(-1,BeachGarnet.pocket(m,-4900,62,4374,true),"inland channel");
    }

    private static CompoundTag save(GoldPanSavedData data) {
        return GoldPanSavedData.CODEC.encodeStart(NbtOps.INSTANCE,data).getOrThrow().asCompound().orElseThrow();
    }

    @Test void oneSharedClaimSurvivesOldSaveUpgradeAndIndependentStockRecovery() {
        var old=new GoldPanSavedData();
        old.stock().pan(12,-3,45);
        old.touch(45);
        assertTrue(old.takeBeachGarnet(50513));
        var tag=save(old);
        assertFalse(tag.contains("pebble_beaches"));
        var data=GoldPanSavedData.CODEC.parse(NbtOps.INSTANCE,tag).getOrThrow();
        assertFalse(data.takeBeachPebble(-1));
        assertEquals(BANDED,BeachGarnet.claim(data,847,50513,true));
        assertTrue(data.isDirty());
        assertEquals(PICKED_OVER,BeachGarnet.claim(data,847,50513,true));
        assertEquals(WORKED,BeachGarnet.claim(data,847,50513,false));
        assertEquals(CLEAR,BeachGarnet.claim(data,847,50514,true));
        assertEquals(FRESH,BeachGarnet.claim(data,847,50514,false));
        assertEquals(old.rows(),data.rows());
        data.touch(1_000_000_000L);
        var loaded=GoldPanSavedData.CODEC.parse(NbtOps.INSTANCE,save(data)).getOrThrow();
        assertTrue(loaded.rows().isEmpty());
        for(int cell:List.of(50513,50514)) {
            assertEquals(PICKED_OVER,BeachGarnet.claim(loaded,847,cell,true));
            assertFalse(loaded.takeBeachGarnet(cell));
        }
        assertTrue(PICKED_OVER.find().isEmpty());
    }

    @Test void onlyExistingMaterialsAndNonIdentifyingFeedback() throws Exception {
        var lang=JsonParser.parseString(Files.readString(Path.of(
                "src/main/resources/assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        assertTrue(lang.has("tooltip.realistic_worldgen.beach_pebbles"));
        for(var wash:List.of(CLEAR,BANDED,PICKED_OVER)) {
            var key=assertInstanceOf(TranslatableContents.class,wash.line().getContents()).getKey();
            var text=lang.get(key).getAsString().toLowerCase(Locale.ROOT);
            assertFalse(text.matches(".*(agate|crystal|garnet|gold|silver|diamond).*"),text);
        }
        for(var id:List.of("banded_agate","rock_crystal_shard"))
            assertNull(SampleCatalog.family(Identifier.fromNamespaceAndPath("realistic_worldgen",id)));
    }
}
