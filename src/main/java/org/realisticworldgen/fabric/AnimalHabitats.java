package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.realisticworldgen.planet.PlanetModel;

/** Hooks at the generation stages that need animal-specific blocks, block entities or living inhabitants. */
public class AnimalHabitats {
    private static final AnimalHabitats EMPTY=new AnimalHabitats();
    private static AnimalHabitats current=EMPTY;

    static void install(AnimalHabitats habitats) { current=habitats; }
    static boolean enabled() { return current!=EMPTY; }
    public static AnimalHabitats current() { return current; }

    void buildMarmotColonies(ChunkAccess chunk,PlanetModel model) {}
    void buildBeaverColonies(ChunkAccess chunk,PlanetModel model,PlanetChunkGenerator generator) {}
    void buildOtterHolts(ChunkAccess chunk,PlanetModel model,PlanetChunkGenerator generator) {}
    void fellTrees(WorldGenLevel level,ChunkAccess chunk,PlanetModel model,PlanetChunkGenerator generator) {}
    void placeBears(WorldGenRegion region,PlanetModel model) {}
    public boolean nestingWoodpecker(Level level,BlockPos pos) { return false; }
}
