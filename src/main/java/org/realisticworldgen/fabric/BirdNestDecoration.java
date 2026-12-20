package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.util.RandomSource;
import org.realisticworldgen.fabric.bird.BirdEggs.Species;
import org.realisticworldgen.fabric.bird.LevelClock;
import org.realisticworldgen.fabric.bird.NestGen;
import org.realisticworldgen.fabric.bird.NestSites;
import org.realisticworldgen.fabric.mob.Spots;
import org.realisticworldgen.planet.PlanetModel;

import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntBinaryOperator;

/** BN-13. THE NESTS A WORLD IS MADE WITH, besides the clutches in its tree hollows (those are {@link TreeHollowDecoration}'s,
 *  which now says whose they are): swiftlet cups on the walls of karst caves, kingfisher burrows in the cut banks of
 *  rivers, flamingo mounds on soda and natron flats. The rules and the placement are {@link NestGen}'s, pure and tested;
 *  this class only reads the chunk, asks the questions the rules ask of a world, and writes what comes back.
 *
 *  Runs after {@link TreeHollowDecoration#place}. A chunk outside every one of the three biomes costs sixteen biome reads
 *  and a sixteen-column heightmap read, and nothing else. Every write is inside the chunk's own sixteen columns, so chunk
 *  order cannot change what a world looks like, and the chunk's random is seeded from the world's seed and the chunk. */
final class BirdNestDecoration {
    private BirdNestDecoration() {}

    /** Karst: the biomes whose caves a cave swiftlet roosts in (tiankeng, tower karst, drowned tower karst). */
    static final Set<ResourceKey<Biome>> KARST=Set.of(TiankengContent.TIANKENG_BIOME,TowerKarstContent.TOWER_KARST_BIOME,
            TowerKarstContent.DROWNED_TOWER_KARST_BIOME);
    /** Kingfishers can use all the surface water classes emitted by PlanetBiomeSource.carvedRiver. */
    static final Set<ResourceKey<Biome>> RIVERS=Set.copyOf(RiverWaterClasses.withClasses(
            java.util.List.of(Biomes.RIVER,Biomes.FROZEN_RIVER)));
    /** The brine flats a flamingo colony builds on. */
    static final Set<ResourceKey<Biome>> BRINE=Set.of(WorldgenContent.SODA_LAKES_BIOME,WorldgenContent.NATRON_LAKES_BIOME);

    /** What this run has placed, for a census line. */
    static final AtomicLong CUPS=new AtomicLong(),BURROWS=new AtomicLong(),MOUNDS=new AtomicLong();

    /** Empty nests still generate and can be used for breeding in either mode. */
    static boolean exists(Species species) {return SupplementalSpawns.custom()&&LevelClock.chickType(species)!=null;}

    static void place(WorldGenLevel level,ChunkAccess chunk,PlanetModel model) {
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        // The surface of the chunk, once: the heightmap that counts water and not leaves.
        int[] tops=new int[256];
        for(int lz=0;lz<16;lz++) for(int lx=0;lx<16;lx++) tops[lz*16+lx]=Heights.top(chunk,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,lx,lz);
        IntBinaryOperator top=(x,z)->tops[(z-minZ)*16+(x-minX)];
        boolean karst=false,river=false,brine=false;
        for(int qz=0;qz<4;qz++) for(int qx=0;qx<4;qx++) {
            int x=minX+qx*4+2,z=minZ+qz*4+2;
            var key=chunk.getNoiseBiome(x>>2,top.applyAsInt(x,z)>>2,z>>2).unwrapKey().orElse(null);
            if(key==null) continue;
            karst|=KARST.contains(key);river|=RIVERS.contains(key);brine|=BRINE.contains(key);
        }
        if(!karst&&!river&&!brine) return;
        var random=RandomSource.create(model.seed^minX*0x9E3779B97F4A7C15L^minZ*0xC2B2AE3D27D4EB4FL^0xB12D5L);
        var terrain=new Terrain(level,top,minX,minZ,new Spots.LoadedColumns(level,minX,minZ));
        if(karst) for(var p:NestGen.cups(terrain,minX,minZ,level.getMinY(),top,random,BirdNestDecoration::exists)) {
            if(level.setBlock(p.pos(),p.state(),2)) CUPS.incrementAndGet();
        }
        if(river) for(var p:NestGen.burrows(terrain,minX,minZ,top,(x,z)->inKeys(chunk,top,x,z,RIVERS),random,BirdNestDecoration::exists)) {
            if(level.setBlock(p.pos(),p.state(),2)) BURROWS.incrementAndGet();
        }
        if(brine) for(var p:NestGen.mounds(terrain,minX,minZ,top,(x,z)->inKeys(chunk,top,x,z,BRINE),random,BirdNestDecoration::exists)) {
            if(level.setBlock(p.pos(),p.state(),2)) MOUNDS.incrementAndGet();
        }
    }
    private static boolean inKeys(ChunkAccess chunk,IntBinaryOperator top,int x,int z,Set<ResourceKey<Biome>> keys) {
        var key=chunk.getNoiseBiome(x>>2,top.applyAsInt(x,z)>>2,z>>2).unwrapKey().orElse(null);
        return key!=null&&keys.contains(key);
    }

    /** The level as {@link NestGen} reads it, with light replaced by the one thing generation knows: the roof. A cell has
     *  sky when the chunk's surface is under it, and is dark when {@link NestGen#ROOF} or more blocks of ground are over
     *  its column. Water searches may reach an available neighbouring column. */
    private record Terrain(WorldGenLevel level,IntBinaryOperator top,int minX,int minZ,Spots.LoadedColumns columns) implements NestSites.Terrain {
        private NestSites.Terrain real() {return new NestSites.LevelTerrain(level);}
        @Override public double topY(BlockPos pos) {return real().topY(pos);}
        @Override public boolean openAt(double x,double y,double z) {return real().openAt(x,y,z);}
        @Override public boolean loaded(BlockPos pos) {return columns.loaded(pos.getX(),pos.getZ());}
        @Override public boolean air(BlockPos pos) {return real().air(pos);}
        @Override public boolean solid(BlockPos pos) {return real().solid(pos);}
        @Override public boolean water(BlockPos pos) {return real().water(pos);}
        @Override public org.realisticworldgen.fabric.bird.BirdBurrowBlock.Bank earth(BlockPos pos) {return real().earth(pos);}
        @Override public boolean stone(BlockPos pos) {return real().stone(pos);}
        @Override public boolean ground(BlockPos pos) {return real().ground(pos);}
        @Override public boolean flat(BlockPos pos) {return real().flat(pos);}
        @Override public boolean dark(BlockPos pos) {return inChunk(pos)&&pos.getY()<=top.applyAsInt(pos.getX(),pos.getZ())-NestGen.ROOF;}
        @Override public boolean sky(BlockPos pos) {return !inChunk(pos)||pos.getY()>top.applyAsInt(pos.getX(),pos.getZ());}
        @Override public boolean hollowVacant(BlockPos pos) {return false;}
        private boolean inChunk(BlockPos pos) {
            int lx=pos.getX()-minX,lz=pos.getZ()-minZ;
            return lx>=0&&lx<16&&lz>=0&&lz<16;
        }
    }
}
