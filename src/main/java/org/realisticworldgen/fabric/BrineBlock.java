package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.InsideBlockEffectApplier;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BucketPickup;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import java.util.Optional;

/** R217. Brine: the dense hypersaline water of a brine pool on the sea floor ({@code BrinePools}).
 *
 *  WHAT IT IS. Minecraft has one water, and brine is water: it is several times as salty as the sea, heavy enough that the
 *  sea floats on it, and it holds no oxygen, only dissolved methane and hydrogen sulfide. So the honest representation is
 *  not a second fluid but water that draws its own boundary. This block's fluid is a water source, always, so a body in it
 *  swims, sinks, drowns and is pushed as in any water, a waterloggable block beside it takes the water in, and a bucket
 *  takes up plain water (it leaves the pool as sea water would, and the salt does not travel). What it adds is the one
 *  thing a player sees at a real brine pool: the interface. Its model is a translucent silvered volume whose faces are
 *  drawn only where brine meets something that is not brine ({@link #skipRendering}), so a pool of it draws as a flat,
 *  faintly reflective sheet lying on the sea floor with the sea over it, and from under that sheet a diver sees its
 *  underside. Its water faces are the sea's own and are culled against the sea, so no second water surface is drawn.
 *
 *  WHAT IT DOES. Anything that swims in dies of it, and what kills it is honest: anoxia. A crab or a fish that wanders into
 *  a brine pool suffocates and pickles there, which is why the Gulf of Mexico's are ringed with dead animals. So every
 *  living body inside the brine takes the game's own drowning damage, {@link #DAMAGE} every {@link #PERIOD} ticks (a heart
 *  a second: a full-health player has ten seconds to get out, a fish under two), whatever its air: breath held from above
 *  still runs out, and Water Breathing and Conduit Power do not help, because both draw oxygen from the water and brine has
 *  none. The undead, which do not breathe, and armour stands are left alone; creative and spectating players are immune
 *  by the game's own rule for drowning. Not poison or wither, which are chemistry and magic the pool does not have; not
 *  suffocation, which is being walled in by a block.
 *
 *  CHEAP AND CONFINED. The check is vanilla's own inside-block hook, {@link #entityInside}, which the game calls only for
 *  the blocks a body's box actually overlaps: nothing outside the brine is ever asked, a block of sea water a hair above
 *  the surface is not brine, and a bucket of it poured elsewhere is plain water. It costs a modulo for every body not due
 *  its check, runs on the server only, at most once in {@link #PERIOD} ticks per body, staggered by its id; a body touching
 *  several brine blocks in the same tick is hurt once, by the damage cooldown. */
public final class BrineBlock extends Block implements BucketPickup {
    /** Ticks between a body's checks: vanilla's own drowning interval. */
    static final int PERIOD=20;
    /** Drowning damage per check: vanilla's own, a heart. */
    static final float DAMAGE=2;

    public BrineBlock(Properties properties) {super(properties);}
    @Override protected FluidState getFluidState(BlockState state) {return Fluids.WATER.getSource(false);}
    /** Nothing to aim at or bump into: brine is targeted and walked through as water is. */
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return Shapes.empty();}
    /** The faces between two brine blocks are not drawn, so a pool is one body with a surface and a shore. */
    @Override protected boolean skipRendering(BlockState state,BlockState neighbor,Direction direction) {
        return neighbor.is(this)||super.skipRendering(state,neighbor,direction);
    }
    @Override protected float getShadeBrightness(BlockState state,BlockGetter level,BlockPos pos) {return 1;}
    /** Its water flows where its neighbours let it, as a waterlogged block's does. */
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighbourPos,BlockState neighbourState,RandomSource random) {
        ticks.scheduleTick(pos,Fluids.WATER,Fluids.WATER.getTickDelay(level));
        return super.updateShape(state,level,ticks,pos,direction,neighbourPos,neighbourState,random);
    }
    @Override protected void entityInside(BlockState state,Level level,BlockPos pos,Entity entity,InsideBlockEffectApplier effects,boolean intersects) {
        if(level instanceof ServerLevel server&&entity instanceof LivingEntity living&&due(living)&&harms(living))
            living.hurtServer(server,server.damageSources().drown(),DAMAGE);
    }
    /** Whether a body's check falls on this tick. */
    static boolean due(LivingEntity entity) {return (entity.tickCount+entity.getId())%PERIOD==0;}
    /** Whether brine hurts this body at all: anything alive that breathes. */
    static boolean harms(LivingEntity entity) {
        return entity.isAlive()&&!entity.isSpectator()&&!(entity instanceof ArmorStand)&&!entity.typeHolder().is(EntityTypeTags.UNDEAD);
    }
    /** A bucket takes up water and leaves the place open, as it does from a bubble column. */
    @Override public ItemStack pickupBlock(LivingEntity user,LevelAccessor level,BlockPos pos,BlockState state) {
        level.setBlock(pos,Blocks.AIR.defaultBlockState(),Block.UPDATE_ALL_IMMEDIATE);
        return new ItemStack(Items.WATER_BUCKET);
    }
    @Override public Optional<SoundEvent> getPickupSound() {return Fluids.WATER.getPickupSound();}
}
