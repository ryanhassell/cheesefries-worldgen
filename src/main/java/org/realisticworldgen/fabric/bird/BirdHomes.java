package org.realisticworldgen.fabric.bird;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.realisticworldgen.fabric.NestPlacement;
import org.realisticworldgen.fabric.bird.BirdEggs.Species;
import org.realisticworldgen.fabric.bird.BirdNestBlock.Kind;
import org.realisticworldgen.fabric.wood.Hollows;
import org.realisticworldgen.fabric.wood.TreeHollowBlock;
import org.realisticworldgen.fabric.wood.TreeHollowBlock.Held;

import java.util.UUID;
import java.util.function.Predicate;

/** A ready-made cup or cavity is an invitation to local adults. No spawn, block entity or chunk ticket. */
public final class BirdHomes {
    private BirdHomes() {}

    public static final int REACH=24;
    private static final int FORK_REACH=10;

    public static boolean accepts(Species species,Kind kind) {
        return kind==Kind.CUP&&species.cupNester()||kind==Kind.HOLLOW&&species.inHollow();
    }

    /** Empty finished cups do not have an owner. Their default species is only a placeholder.
     * A partially built cup may only be finished by its own species. Never clear a deposited item. */
    public static boolean available(BlockState state,Species species) {
        if(state.getBlock() instanceof BirdNestBlock)
            return state.getValue(BirdNestBlock.KIND)==Kind.CUP&&cupAvailable(species,state);
        if(!species.inHollow()||!(state.getBlock() instanceof TreeHollowBlock)) return false;
        return cavityAvailable(state.getValue(TreeHollowBlock.HELD),state.getValue(TreeHollowBlock.SPECIES));
    }

    static boolean cupAvailable(Species species,BlockState state) {
        return species.cupNester()&&BirdNestBlock.empty(state)&&state.getValue(BirdNestBlock.HATCH)==0
                &&(BirdNestBlock.finished(state)||state.getValue(BirdNestBlock.SPECIES)==species);
    }

    static boolean cavityAvailable(Held held,Species owner) {
        return held.open()&&held.eggs()==0&&!held.kept(owner);
    }

    /** Every access, including the entrance just over a chunk seam, must be loaded. */
    private static boolean air(LevelReader level,BlockPos pos) {
        return level.hasChunkAt(pos)&&level.getBlockState(pos).isAir();
    }

    static boolean entrance(BlockPos at,Direction facing,Predicate<BlockPos> air) {
        if(facing!=null) {
            var mouth=at.relative(facing);
            if(!air.test(mouth)) return false;
            return air.test(mouth.relative(facing))||air.test(mouth.above())||air.test(mouth.below());
        }
        if(!air.test(at.above())) return false;
        for(var face:Direction.Plane.HORIZONTAL) {
            var side=at.relative(face);
            if(air.test(side)&&air.test(side.above())) return true;
        }
        return air.test(at.above(2));
    }

    /** A cup may sit in a hedge, on persistent player leaves, or in a living canopy under an overhang.
     * Only a clear air cell above a fork is used. No clipping or replacement of existing plants or decor. */
    public static boolean fork(LevelReader level,BlockPos pos) {
        if(!air(level,pos)||!level.getBlockState(pos.below()).is(BlockTags.LEAVES)) return false;
        for(var face:Direction.Plane.HORIZONTAL) {
            var other=pos.below().relative(face);
            if(!level.hasChunkAt(other)) continue;
            var side=level.getBlockState(other);
            if(side.is(BlockTags.LOGS)||side.is(BlockTags.LEAVES)||level.getBlockState(other.above()).is(BlockTags.LOGS))
                return entrance(pos,null,p->air(level,p));
        }
        return false;
    }

    /** Keep live drilling and bark removal away from houses. Check the entire column,
     * including attached walls, persistent leaves, the roof and the footing. */
    public static boolean wildTrunk(LevelReader level,BlockPos at) {
        if(!level.hasChunkAt(at)||!Hollows.trunk(level.getBlockState(at))) return false;
        var base=Hollows.base(level,at);
        if(base==null||!level.getBlockState(base.below()).is(BlockTags.DIRT)) return false;
        int height=Hollows.height(level,base);
        if(height<Hollows.TRUNK_LEAST||height>=Hollows.TRUNK_MOST||at.getY()>=base.getY()+height) return false;
        for(int y=0;y<=height;y++) {
            var pos=base.above(y);
            if(NestPlacement.protectedBlock(level.getBlockState(pos))) return false;
            for(var face:Direction.Plane.HORIZONTAL) {
                var side=pos.relative(face);
                if(!level.hasChunkAt(side)||NestPlacement.protectedBlock(level.getBlockState(side))) return false;
            }
        }
        return true;
    }

    public static boolean accessible(LevelReader level,BlockPos at,BlockState state,Species species) {
        return accessible(level,at,state,species,true);
    }

    /** Water is checked when choosing a site and again before writing, never on every sitting tick. */
    public static boolean accessible(LevelReader level,BlockPos at,BlockState state,Species species,boolean checkWater) {
        if(!level.hasChunkAt(at)) return false;
        if(state.getBlock() instanceof TreeHollowBlock) {
            if(!species.inHollow()||!entrance(at,state.getValue(TreeHollowBlock.FACING),p->air(level,p))) return false;
            return !checkWater||species!=Species.DUCK||NestSites.waterWithin(new NestSites.LevelTerrain(level),at,NestSites.DUCK_WATER,3);
        }
        return state.getBlock() instanceof BirdNestBlock&&state.getValue(BirdNestBlock.KIND)==Kind.CUP
                &&species.cupNester()&&state.canSurvive(level,at)&&entrance(at,null,p->air(level,p));
    }

    /** A hatched, still occupied bed and a squirrel asleep in a hollow can both look empty in block data. */
    public static boolean vacant(ServerLevel level,BlockPos at,UUID self,UUID mate) {
        return level.getEntitiesOfClass(LivingEntity.class,new AABB(at),
                e->e.isAlive()&&!e.getUUID().equals(self)&&!e.getUUID().equals(mate)).isEmpty();
    }

    /** Search only loaded sections whose palette contains an actual candidate. The small radius
     * for a new cup is deliberate. An existing nest or hollow is always tried before any building. */
    public static BlockPos find(ServerLevel level,BlockPos from,Species species,UUID self,UUID mate,
                                Predicate<BlockPos> free,boolean build) {
        if(!species.cupNester()&&!species.inHollow()) return null;
        var source=level.getChunkSource();
        var found=Nests.nearLoaded(from,REACH,1,level.getMinSectionY(),s->available(s,species),key->{
            var chunk=source.getChunkNow(ChunkPos.getX(key),ChunkPos.getZ(key));
            return chunk==null?null:chunk.getSections();
        },at->level.getWorldBorder().isWithinBounds(at)&&free.test(at)
                &&accessible(level,at,level.getBlockState(at),species)&&vacant(level,at,self,mate));
        if(!found.isEmpty()) return found.getFirst();
        if(!build||!species.cupNester()) return null;
        var leaves=Nests.nearLoaded(from,FORK_REACH,1,level.getMinSectionY(),s->s.is(BlockTags.LEAVES),key->{
            var chunk=source.getChunkNow(ChunkPos.getX(key),ChunkPos.getZ(key));
            return chunk==null?null:chunk.getSections();
        },leaf->{
            var at=leaf.above();
            return level.getWorldBorder().isWithinBounds(at)&&fork(level,at)&&free.test(at)&&vacant(level,at,self,mate);
        });
        return leaves.isEmpty()?null:leaves.getFirst().above();
    }
}
