package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.InsideBlockEffectApplier;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;

import java.util.Optional;

/**
 * Non-renewable liquid mercury. It uses Minecraft's conventional flowing-fluid engine, but it never duplicates source
 * blocks and never displaces another liquid or a block. A placed source therefore spreads only into open air, at a
 * deliberately slower bounded cadence than water; this is native gameplay flow, not conserved-volume hydrodynamics.
 */
public abstract class MercuryFluid extends FlowingFluid {
    public static final int TICK_DELAY=10,SLOPE_FIND_DISTANCE=3,DROP_OFF=1;
    /** Poison II remains for thirty seconds after the last refresh; contact checks are staggered to once per second. */
    public static final int POISON_DURATION=600,POISON_AMPLIFIER=1,POISON_REFRESH_TICKS=20;

    @Override public Fluid getFlowing(){return MercuryContent.FLOWING_MERCURY;}
    @Override public Fluid getSource(){return MercuryContent.MERCURY;}
    @Override public Item getBucket(){return MercuryContent.MERCURY_BUCKET;}
    @Override protected boolean canConvertToSource(ServerLevel level){return false;}
    @Override protected void beforeDestroyingBlock(LevelAccessor level,BlockPos pos,BlockState state) {
        // Flow is restricted to air, so this is only a defensive fallback for an engine-side race.
        Block.dropResources(state,level,pos,state.hasBlockEntity()?level.getBlockEntity(pos):null);
    }
    @Override public int getSlopeFindDistance(LevelReader level){return SLOPE_FIND_DISTANCE;}
    @Override public int getDropOff(LevelReader level){return DROP_OFF;}
    @Override public int getTickDelay(LevelReader level){return TICK_DELAY;}
    @Override public BlockState createLegacyBlock(FluidState state) {
        return MercuryContent.MERCURY_BLOCK.defaultBlockState()
                .setValue(MercuryLiquidBlock.LEVEL,getLegacyLevel(state));
    }
    @Override public boolean isSame(Fluid fluid) {
        return fluid==MercuryContent.MERCURY||fluid==MercuryContent.FLOWING_MERCURY;
    }
    @Override public boolean canBeReplacedWith(FluidState state,BlockGetter level,BlockPos pos,Fluid incoming,
                                                Direction direction) {
        return false;
    }
    @Override protected float getExplosionResistance(){return 100;}
    @Override public Optional<SoundEvent> getPickupSound(){return Optional.of(SoundEvents.BUCKET_FILL);}

    /**
     * Custom fluids are intentionally not tagged as water or lava, so they need their own modest immersion response.
     * Apply drag once at the entity's feet even when a tall entity intersects two fluid blocks; any actual body contact
     * receives the toxic effect.
     */
    @Override protected void entityInside(Level level,BlockPos pos,Entity entity,InsideBlockEffectApplier effects) {
        // Drag is applied once at the feet; toxic contact applies for any mercury voxel the body actually intersects.
        if(entity.blockPosition().equals(pos))entity.setDeltaMovement(denseLiquidMotion(entity.getDeltaMovement()));
        if(level instanceof ServerLevel&&entity instanceof LivingEntity living&&poisonEligible(living.isAlive(),living.isSpectator())) {
            var current=living.getEffect(MobEffects.POISON);int amplifier=current==null?-1:current.getAmplifier();
            if(poisonShouldApply(living.tickCount,living.getId(),amplifier))living.addEffect(poisonEffect());
        }
    }

    static boolean poisonEligible(boolean alive,boolean spectator) {return alive&&!spectator;}

    static boolean poisonDue(int tickCount,int entityId) {
        return Math.floorMod(tickCount+entityId,POISON_REFRESH_TICKS)==0;
    }

    /** Missing or weaker poison is upgraded on first contact; an existing Poison II-or-stronger effect is refreshed once/sec. */
    static boolean poisonShouldApply(int tickCount,int entityId,int currentAmplifier) {
        return currentAmplifier<POISON_AMPLIFIER||poisonDue(tickCount,entityId);
    }

    static MobEffectInstance poisonEffect() {
        return new MobEffectInstance(MobEffects.POISON,POISON_DURATION,POISON_AMPLIFIER,false,true,true);
    }

    static Vec3 denseLiquidMotion(Vec3 motion) {
        if(motion==null||!Double.isFinite(motion.x)||!Double.isFinite(motion.y)||!Double.isFinite(motion.z))
            throw new IllegalArgumentException("finite entity motion required");
        double y=motion.y<0?Math.max(-.08,motion.y*.45+.035):Math.min(.12,motion.y*.75+.02);
        return new Vec3(motion.x*.65,y,motion.z*.65);
    }

    /** Restricts engine spread to empty space or another state of this same fluid. */
    static boolean mayFlowInto(BlockState target) {
        return target.isAir()||(!target.getFluidState().isEmpty()
                &&(target.getFluidState().getType()==MercuryContent.MERCURY
                    ||target.getFluidState().getType()==MercuryContent.FLOWING_MERCURY));
    }

    @Override protected void spreadTo(LevelAccessor level,BlockPos pos,BlockState target,Direction direction,
                                      FluidState flowing) {
        if(mayFlowInto(target))super.spreadTo(level,pos,target,direction,flowing);
    }

    public static final class Source extends MercuryFluid {
        @Override public int getAmount(FluidState state){return 8;}
        @Override public boolean isSource(FluidState state){return true;}
    }

    public static final class Flowing extends MercuryFluid {
        @Override protected void createFluidStateDefinition(StateDefinition.Builder<Fluid,FluidState> builder) {
            super.createFluidStateDefinition(builder);builder.add(LEVEL);
        }
        @Override public int getAmount(FluidState state){return state.getValue(LEVEL);}
        @Override public boolean isSource(FluidState state){return false;}
    }
}
