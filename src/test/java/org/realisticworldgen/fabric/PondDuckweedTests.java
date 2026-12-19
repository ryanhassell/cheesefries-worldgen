package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PondDuckweedTests {
    @Test void registeredPondEdgesQualifyOnlyWhileFlooded() {
        var level=EmptyBlockGetter.INSTANCE;
        long[] floors={BlockPos.asLong(-17,64,7),BlockPos.asLong(-16,65,7)};
        var deep=new BlockPos(-17,67,7);
        var shallow=new BlockPos(-16,67,7);
        try {
            assertFalse(DuckweedLife.STANDING.at(level,deep));
            StandingWater.add(level,floors);
            assertTrue(DuckweedLife.STANDING.at(level,deep));
            assertTrue(DuckweedLife.STANDING.at(level,shallow));
            assertFalse(DuckweedLife.STANDING.at(level,shallow.east()));
            boolean natural=DuckweedLife.natural(false,DuckweedLife.STANDING.at(level,deep));
            assertTrue(DuckweedLife.mayColonise(0,2,1,natural,0));
            assertFalse(DuckweedLife.mayColonise(0,2,DuckweedLife.NINE_CAP,natural,0));
            assertFalse(DuckweedLife.mayColonise(0,2,1,natural,DuckweedLife.INHABITED_LIMIT));
            StandingWater.remove(level,floors,65);
            assertFalse(DuckweedLife.STANDING.at(level,shallow));
            assertTrue(DuckweedLife.STANDING.at(level,deep));
            StandingWater.remove(level,floors,64);
            assertFalse(DuckweedLife.STANDING.at(level,deep));
        } finally {
            StandingWater.clear(level);
        }
    }
}
