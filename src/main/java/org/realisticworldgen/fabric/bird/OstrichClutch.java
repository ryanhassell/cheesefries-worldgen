package org.realisticworldgen.fabric.bird;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.AgeableMob;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import static org.realisticworldgen.fabric.bird.BirdEggs.Species.OSTRICH;
import static org.realisticworldgen.fabric.bird.BirdNestBlock.*;

/** The runner has no flight or nest-building interface. Keep the clock usable without Wildlife installed. */
public final class OstrichClutch {
    private OstrichClutch() {}

    public interface Bird {
        boolean guarding(BlockPos pos);
        boolean male();
        void hatch(boolean male,UUID father);
    }

    static void tick(ServerLevel level,BlockPos pos,BlockState state,RandomSource random) {
        if(!level.hasChunkAt(pos)||level.getBlockState(pos)!=state||state.getValue(KIND)!=Kind.SCRAPE
                ||!finished(state)||empty(state)||state.getValue(HATCH)==EggClock.NESTLINGS) return;
        var env=new LevelClock.LevelEnv(level,pos,random,OSTRICH);
        if(state.getValue(HATCH)<EggClock.VERY_CRACKED) {
            EggClock.tick(env,new LevelClock.NestSite(level,pos,state));
            return;
        }
        if(!EggClock.passes(env,1)) return;
        var type=LevelClock.chickType(OSTRICH);
        if(type==null||!level.getWorldBorder().isWithinBounds(pos)) return;
        var family=level.getEntitiesOfClass(AgeableMob.class,new AABB(pos).inflate(EggClock.COUNT_RADIUS),
                e->e.isAlive()&&e.getType()==type);
        int room=OSTRICH.localCap()-family.size();
        if(room<=0) return;
        UUID father=null;
        double best=12*12;
        for(var adult:family) {
            if(adult.isBaby()||!(adult instanceof Bird bird)||!bird.male()) continue;
            // A temporary visitor vanishes at unload. Never bind a saved chick to that UUID.
            if(!adult.shouldBeSaved()) continue;
            if(bird.guarding(pos)) {father=adult.getUUID();break;}
            double distance=adult.distanceToSqr(Vec3.atCenterOf(pos));
            if(distance<best) {best=distance;father=adult.getUUID();}
        }
        // Only count a successful add. A blocked exit, a full family or a rejected add leaves viable eggs.
        boolean firstMale=random.nextBoolean();
        int born=0;
        for(var side:Direction.Plane.HORIZONTAL) {
            if(born>=room||empty(state)||!level.hasChunkAt(pos)||level.getBlockState(pos)!=state) break;
            var exit=pos.relative(side);
            if(!level.hasChunkAt(exit)||!level.getWorldBorder().isWithinBounds(exit)
                    ||!level.getBlockState(exit).isAir()||!level.getBlockState(exit.above()).isAir()) continue;
            var floor=level.getBlockState(exit.below());
            if(!floor.is(Blocks.GRASS_BLOCK)&&!floor.is(Blocks.DIRT)&&!floor.is(Blocks.COARSE_DIRT)
                    &&!floor.is(Blocks.SAND)&&!floor.is(Blocks.RED_SAND)) continue;
            var at=Vec3.atBottomCenterOf(exit);
            if(!level.getEntitiesOfClass(LivingEntity.class,new AABB(exit),LivingEntity::isAlive).isEmpty()) continue;
            if(!(type.create(level,EntitySpawnReason.BREEDING) instanceof AgeableMob chick)
                    ||!(chick instanceof Bird young)) break;
            chick.setAge(EggClock.CHICK_AGE);
            young.hatch(Courtship.clutchMale(firstMale,born),father);
            chick.snapTo(at,random.nextFloat()*360F,0F);
            if(!level.noCollision(chick,chick.getBoundingBox())) continue;
            var next=withEggs(state,state.getValue(EGGS)-1);
            if(level.getBlockState(pos)!=state||!level.setBlock(pos,next,2)||level.getBlockState(pos)!=next) break;
            if(!level.addFreshEntity(chick)) {
                if(level.hasChunkAt(pos)&&level.getBlockState(pos)==next) level.setBlock(pos,state,2);
                break;
            }
            state=next;
            env.shellBurst(OSTRICH,at);
            if(born++==0) env.hatchSound(OSTRICH);
        }
        if(level.hasChunkAt(pos)) NestLedger.touch(level,pos);
    }
}
