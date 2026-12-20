package org.realisticworldgen.fabric;

import net.minecraft.util.RandomSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.realisticworldgen.fabric.wood.HollowTable;
import org.realisticworldgen.fabric.wood.Wood;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

final class SupplementalSpawnsTests {
    @TempDir Path dir;

    @AfterEach void reset() {SupplementalSpawns.configure(false,dir);}

    private Path set(String text) throws IOException {
        var file=Files.writeString(dir.resolve("cheesefries-mobs.properties"),text);
        SupplementalSpawns.configure(true,dir);
        assertEquals(text,Files.readString(file));
        return file;
    }

    @Test void missingMobsOrSettingsCannotEnableExtraWildlife() throws IOException {
        SupplementalSpawns.configure(true,dir);
        assertFalse(SupplementalSpawns.custom());
        assertFalse(Files.exists(dir.resolve("cheesefries-mobs.properties")));
        for(String text:new String[]{"","anotherFlag=true","customSpawnRates=false",
                "customSpawnRates=1","customSpawnRates=true\nbad=\\uXX00"}) {
            set(text);
            assertFalse(SupplementalSpawns.custom(),text);
        }
        set("customSpawnRates=true");
        reset();
        assertFalse(SupplementalSpawns.custom(),"leftover config after removing Mobs");
    }

    @Test void optInFollowsJavaPropertiesAndIsReadOnlyAtStartup() throws IOException {
        var file=set("# comment\ncustomSpawnRates =  TrUe  \n");
        assertTrue(SupplementalSpawns.custom());
        Files.writeString(file,"customSpawnRates=false");
        assertTrue(SupplementalSpawns.custom());
        SupplementalSpawns.configure(true,dir);
        assertFalse(SupplementalSpawns.custom());
    }

    @Test void vanillaNeedsNoWorldOrSeasonReadsForStocking() {
        reset();
        assertFalse(SupplementalSpawns.stock(null));
        assertDoesNotThrow(()->SalmonRun.stock(null,null));
        assertDoesNotThrow(()->RiverMarginLife.lay(null,null));
    }

    @Test void hollowBedsAndLootMatchAcrossModesAndOnlyOptInHasWildClutches() throws IOException {
        for(boolean enabled:new boolean[]{false,true}) {
            set("customSpawnRates="+enabled);
            var reference=RandomSource.create(847);
            var actual=RandomSource.create(847);
            int clutches=0;
            for(int i=0;i<5000;i++) {
                boolean high=(i&1)==0;
                var original=HollowTable.pick(reference,new HollowTable.Where(Wood.OAK,true,high,.6));
                var placed=TreeHollowDecoration.content(actual,true,Wood.OAK,high,.6);
                if(original.eggs()>0) clutches++;
                assertSame(!enabled&&original.eggs()>0?original.withEggs(0):original,placed);
            }
            assertTrue(clutches>100);
            assertEquals(reference.nextLong(),actual.nextLong());
        }
    }

    @Test void generatorNestsKeepTheirSeedSequenceEvenWithoutResidentBees() throws IOException {
        for(boolean enabled:new boolean[]{false,true}) {
            set("customSpawnRates="+enabled);
            var reference=RandomSource.create(19);
            var actual=RandomSource.create(19);
            var expected=new ArrayList<Integer>();
            var stored=new ArrayList<Integer>();
            for(int i=0;i<100;i++) {
                int n=2+reference.nextInt(2);
                for(int bee=0;bee<n;bee++) expected.add(reference.nextInt(599));
                TreeHollowDecoration.seedBees(actual,stored::add);
            }
            if(enabled) assertEquals(expected,stored);
            else assertTrue(stored.isEmpty());
            assertEquals(reference.nextLong(),actual.nextLong());
        }
    }
}
