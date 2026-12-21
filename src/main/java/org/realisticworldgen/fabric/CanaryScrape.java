package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.fabric.bird.BirdContent;
import org.realisticworldgen.fabric.bird.BirdEggs;
import org.realisticworldgen.fabric.bird.BirdNestBlock;

/** MB-120. At most one finished scrape per fynbos stand chunk. No extra column search or shared random draws. */
final class CanaryScrape {
    private CanaryScrape() {}

    static void place(WorldGenLevel level,BlockPos shrub,long seed) {
        var random=draw(seed,shrub);
        if(random==null||!level.getBlockState(shrub).is(FynbosContent.ERICA))return;
        BlockPos at=beside(level,shrub,random.nextInt(4));
        if(at==null||!level.ensureCanWrite(at))return;
        boolean live=BirdNestDecoration.exists(BirdEggs.Species.CANARY);
        level.setBlock(at,clutch(BirdContent.BIRD_NEST.defaultBlockState(),live,random),2);
    }

    static RandomSource draw(long seed,BlockPos shrub) {
        var random=RandomSource.create(seed^Mth.getSeed(shrub)^0xCA4A2E57L);
        return random.nextInt(8)==0?random:null;
    }

    /** Try the four neighbours of an interior shrub in a seeded order. Leave every plant intact. */
    static BlockPos beside(BlockGetter level,BlockPos shrub,int first) {
        int x=shrub.getX()&15,z=shrub.getZ()&15;
        if(x==0||x==15||z==0||z==15)return null;
        for(int i=0;i<4;i++) {
            var at=shrub.relative(Direction.from2DDataValue((first+i)&3));
            if(!level.getBlockState(at).isAir()||!level.getBlockState(at.above()).isAir())continue;
            var floor=level.getBlockState(at.below());
            if(floor.is(Blocks.PODZOL)||floor.is(Blocks.COARSE_DIRT)||floor.is(Blocks.SAND)
                    ||floor.is(Blocks.GRASS_BLOCK)||floor.is(Blocks.DIRT))return at;
        }
        return null;
    }

    static BlockState clutch(BlockState nest,boolean live,RandomSource random) {
        return nest.setValue(BirdNestBlock.KIND,BirdNestBlock.Kind.SCRAPE)
                .setValue(BirdNestBlock.SPECIES,BirdEggs.Species.CANARY)
                .setValue(BirdNestBlock.BUILT,BirdNestBlock.STAGES)
                .setValue(BirdNestBlock.HATCH,0)
                .setValue(BirdNestBlock.EGGS,live?1+random.nextInt(2):0);
    }
}
