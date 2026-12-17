package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;

/** R201: the Subterranean River biome, and the one spawn rule it needs that vanilla does not give it.
 *
 *  Axolotls need nothing: vanilla spawns them in water over clay, and the carve lays clay in the river's still pools,
 *  so they come to the pools and stay out of the dry passage by vanilla's own placement type. Glow squid are the
 *  exception. Vanilla admits them only at least 33 blocks under sea level, in total darkness, in water -- the right
 *  rule for the deep flooded caves it was written for, and one no cave river can meet, because every cave river is
 *  graded to a surface river above sea level. So inside this biome alone the depth term is dropped. Darkness and
 *  water are kept exactly as vanilla has them, the natural spawner's category caps and the biome's spawn costs still
 *  apply, and a squid never spawns in a lit pool under a glow-worm colony. */
public final class SubterraneanRiver {
    public static final ResourceKey<Biome> BIOME=ResourceKey.create(Registries.BIOME,
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"subterranean_river"));
    public static final net.minecraft.tags.TagKey<Biome> FAMILY=net.minecraft.tags.TagKey.create(Registries.BIOME,
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"subterranean_river_family"));
    private SubterraneanRiver() {}
    /** Asked from play: glow squid in these caves "always be babies that wont grow up", because a cave river has not
     *  the food to raise a giant squid.
     *
     *  Whether a squid being finalised here is cave-born: spawned by the world itself -- the natural spawner, or chunk
     *  generation -- in the Subterranean River or Luminescent Caves. A squid from a spawn egg, a bucket, a command or a
     *  breeding pair is not, and neither is one that later swims into these waters. The answer is written onto the
     *  squid once, at spawn, as vanilla's own age lock, so it goes with the squid wherever it swims afterwards. */
    public static boolean staysSmall(ServerLevelAccessor level,BlockPos pos,net.minecraft.world.entity.EntitySpawnReason reason) {
        if(reason!=net.minecraft.world.entity.EntitySpawnReason.NATURAL&&reason!=net.minecraft.world.entity.EntitySpawnReason.CHUNK_GENERATION) return false;
        var biome=level.getBiome(pos);
        return biome.is(FAMILY)||biome.is(BIOME)||biome.is(GlowCaveDecoration.BIOME);
    }
    /** Whether a glow squid may spawn at a position that vanilla's own rule refused. */
    public static boolean admitsGlowSquid(ServerLevelAccessor level,BlockPos pos) {
        return level.getBlockState(pos).is(Blocks.WATER)&&level.getRawBrightness(pos,0)==0
                &&(level.getBiome(pos).is(FAMILY)||level.getBiome(pos).is(BIOME));
    }
}
