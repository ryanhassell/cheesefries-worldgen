package org.realisticworldgen.fabric;

import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.GlacialLakes;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetModel;

/** SURFACE-1. The ground of a glacial-flour lake ({@link GlacialLakes}): the pale silt the meltwater settles out is the lake's
 *  bed and the band of its bank, so the water over it is lit from below -- milky, turquoise, opaque -- and the shore it laps
 *  is the colour of the powder, which is what makes the lake read from a long way off against the grey rock round it.
 *
 *  Per column, after the surface pass, over any block store, so the generator lays a chunk and a test lays it in memory by
 *  the same code:
 *  <ul>
 *  <li>THE BED. Under the lake's own water the top {@link GlacialLakes#BED_DEPTH} blocks of ground are glacial flour, however
 *      deep the water is: the flour is what the lake is full of and it falls to the bottom everywhere.</li>
 *  <li>THE BANK. On the ragged band of low ground beside the water ({@link GlacialLakes#bankLake}) the top two blocks are
 *      flour with the odd patch of pale gravel where the flats dried and the wind took the fine part; whatever grew on the
 *      ground there is cleared, since silt this fine and this barren carries nothing.</li>
 *  </ul>
 *  Only the lake's own ground and only the chunk's own columns, every decision a pure function of the planet and the
 *  coordinates, so the blocks a chunk gets do not depend on which chunk was generated first. */
final class GlacialLakeBlocks {
    private GlacialLakeBlocks() {}
    /** Natural strata the flour may bury, including optional rocks supplied by the speleothem lane after this branch. */
    static final TagKey<Block> SETTLES_ON=TagKey.create(Registries.BLOCK,Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"glacial_flour_settles_on"));
    interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
    }
    /** Columns of flour laid by the last chunks, for the smoke's log. */
    static final java.util.concurrent.atomic.AtomicLong BED=new java.util.concurrent.atomic.AtomicLong(),BANK=new java.util.concurrent.atomic.AtomicLong();

    /** Ground the silt settles on: soil, sand, gravel, clay and mud, and the rock a thin soil lay over. Never ice, wood, ore
     *  or anything built. */
    static boolean settles(BlockState state) {
        return StoneForestBlocks.soil(state)||state.is(BlockTags.SAND)||state.is(Blocks.GRAVEL)||state.is(Blocks.CLAY)
                ||state.is(Blocks.STONE)||state.is(Blocks.ANDESITE)||state.is(Blocks.GRANITE)||state.is(Blocks.DIORITE)
                ||state.is(Blocks.DEEPSLATE)||state.is(Blocks.TUFF)||state.is(Blocks.COBBLESTONE)||state.is(Blocks.SANDSTONE)
                // Keep the concrete current palette here as well as in the datapack tag: plain JUnit registers blocks but does not bind
                // datapack tags, while the optional tag entries let later rock lanes extend the production rule without a code dependency.
                ||state.is(RockContent.ROCKS_TAG)
                ||state.is(WorldgenContent.GYPSUM)||state.is(WorldgenContent.HALITE)
                ||state.is(SETTLES_ON)
                ||state.is(WorldgenContent.GLACIAL_FLOUR);
    }
    // The wet surface pass lays raw basalt and tuff side by side as volcanic sediment.
    // Bury both under the lake's flour without widening the dry bank rule.
    static boolean settlesOnBed(BlockState state) {
        return state.is(Blocks.BASALT)||settles(state);
    }
    static void build(PlanetModel model,GlacialLakes lakes,int minX,int minZ,int minY,int maxY,
                      java.util.function.IntBinaryOperator ground,Store store) {
        if(lakes.count()==0) return;
        // The gate: this chunk's corners and middle against the lakes' own reach, a bitset read each.
        if(!(lakes.near(minX,minZ)||lakes.near(minX+15,minZ)||lakes.near(minX,minZ+15)||lakes.near(minX+15,minZ+15)||lakes.near(minX+8,minZ+8))) return;
        var flour=WorldgenContent.GLACIAL_FLOUR.defaultBlockState();
        var gravel=Blocks.GRAVEL.defaultBlockState();
        var air=Blocks.AIR.defaultBlockState();
        long seed=model.seed;
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            var s=model.column(bx,bz);
            int lake=lakes.claimant(s,bx,bz);
            if(lake<0) continue;
            int top=ground.applyAsInt(bx,bz);
            if(top<=minY+4||top>=maxY-8) continue;
            boolean water=Double.isFinite(s.water())&&s.water()>s.height();
            if(water) {
                for(int y=top;y>top-GlacialLakes.BED_DEPTH&&y>minY+2;y--) {
                    var old=store.get(bx,y,bz);
                    if(settlesOnBed(old)&&!old.is(WorldgenContent.GLACIAL_FLOUR)) {store.set(bx,y,bz,flour);if(y==top) BED.incrementAndGet();}
                }
                continue;
            }
            // The bank: only the bank's own ground, which the model reads as the low ragged band beside the water, so a
            // ledge that stands over it or a cliff behind it is left alone.
            var surface=store.get(bx,top,bz);
            if(!settles(surface)) continue;
            double u=Noise.unit(Noise.mix(seed^0xF1A0L^((long)bx*0x9E3779B97F4A7C15L)^((long)bz*0xC2B2AE3D27D4EB4FL)));
            double patch=.5+.5*Noise.value(seed^0xF1A1L,bx/5.0,0,bz/5.0);
            var top0=u<.10*patch?gravel:flour;
            store.set(bx,top,bz,top0);
            if(top-1>minY+2&&settles(store.get(bx,top-1,bz))) store.set(bx,top-1,bz,flour);
            for(int y=top+1;y<=Math.min(maxY-2,top+3);y++) {
                var over=store.get(bx,y,bz);
                if(!over.isAir()&&over.canBeReplaced()&&over.getFluidState().isEmpty()) store.set(bx,y,bz,air);
            }
            BANK.incrementAndGet();
        }
    }
}
