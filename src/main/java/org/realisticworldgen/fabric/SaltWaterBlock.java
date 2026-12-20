package org.realisticworldgen.fabric;

import com.google.common.collect.MapMaker;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.InsideBlockEffectApplier;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BucketPickup;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import java.util.Map;
import java.util.Optional;

/** R275. Salt water: the sea water that has come in under a coastal karst and stands in an anchialine cave below the fresh
 *  water floating on it ({@code AnchialineCaves}).
 *
 *  WHAT IT IS. Minecraft has one water, and this is water: a diver swims, sinks, breathes and drowns in it as in any
 *  other, a waterloggable block beside it takes the water in, and a bucket takes up plain water, because the salt does not
 *  travel. What it adds is the two things a diver at a halocline actually meets.
 *
 *  IT IS DENSER, and that is felt rather than read. A body that crosses down through the halocline into water several
 *  percent heavier than the fresh water above becomes buoyant in it and drifts back up unless it swims; in Yucatan this is
 *  the first thing a diver notices, before the layer is even seen. So every body inside salt water is lifted {@link #LIFT}
 *  a tick while it is sinking or hanging, to a drift of {@link #LIFT_MAX}: about a block a second, enough that staying
 *  under the layer is something a swimmer does on purpose and never enough to throw anybody anywhere.
 *
 *  IT DRAWS ITS OWN BOUNDARY. The model is a translucent volume whose faces are drawn only where the salt water meets
 *  something that is neither salt water nor the halocline over it ({@link #skipRendering}), so a body of it is one volume
 *  with a surface and not a lattice of panes, the halocline alone draws the interface between the two waters (rather than
 *  both drawing it into each other), and where the cave opens into the sea the boundary between the cave's water and the
 *  ocean's is a face a diver can see.
 *
 *  Its own light is what the cave gives it. Nothing lives in it that is not blind (R291, R292). */
public final class SaltWaterBlock extends Block implements BucketPickup {
    /** Lift a tick, and the drift it may build to, in blocks a tick. */
    static final double LIFT=.012,LIFT_MAX=.045;

    private final Lift<Entity> lift=new Lift<>();

    /** Vanilla visits every overlapping block, including several layers and columns for one swimmer.
     *  Weak keys compare by identity so the two sides of an integrated game can share an entity ID
     *  without sharing a push, and this block never keeps a departed body or its level alive. */
    static final class Lift<T> {
        private final Map<T,Integer> lastTick=new MapMaker().weakKeys().makeMap();

        double velocity(T body,int tick,double y) {
            if(y>=LIFT_MAX) return y;
            Integer last=lastTick.get(body);
            if(last!=null&&last==tick) return y;
            lastTick.put(body,tick);
            return Math.min(LIFT_MAX,y+LIFT);
        }
    }

    public SaltWaterBlock(Properties properties) {super(properties);}
    @Override protected FluidState getFluidState(BlockState state) {return Fluids.WATER.getSource();}
    /** Nothing to aim at or bump into: salt water is targeted and swum through as water is. */
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return Shapes.empty();}
    /** The faces between two blocks of salt water are not drawn, and neither is the one under the halocline: the layer
     *  above draws that interface once, from its own side, so no two surfaces fight over the same plane. */
    @Override protected boolean skipRendering(BlockState state,BlockState neighbor,Direction direction) {
        return neighbor.is(this)||neighbor.is(AnchialineContent.HALOCLINE)||super.skipRendering(state,neighbor,direction);
    }
    @Override protected float getShadeBrightness(BlockState state,BlockGetter level,BlockPos pos) {return 1;}
    /** Its water flows where its neighbours let it, as a waterlogged block's does. */
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighbourPos,BlockState neighbourState,RandomSource random) {
        ticks.scheduleTick(pos,Fluids.WATER,Fluids.WATER.getTickDelay(level));
        return super.updateShape(state,level,ticks,pos,direction,neighbourPos,neighbourState,random);
    }
    /** The lift. On both sides, because it is motion and a push the server alone applied would stutter; and through
     *  vanilla's own inside-block hook, so it costs nothing to anything that is not in the water. */
    @Override protected void entityInside(BlockState state,Level level,BlockPos pos,Entity entity,InsideBlockEffectApplier effects,boolean intersects) {
        if(entity.isSpectator()||entity.isNoGravity()) return;
        if(entity instanceof LivingEntity living&&!living.isAlive()) return;
        var v=entity.getDeltaMovement();
        double y=lift.velocity(entity,entity.tickCount,v.y);
        if(y>v.y) entity.setDeltaMovement(v.x,y,v.z);
    }
    /** A bucket takes up water and leaves the place open, as it does from brine. */
    @Override public ItemStack pickupBlock(LivingEntity user,LevelAccessor level,BlockPos pos,BlockState state) {
        level.setBlock(pos,Blocks.AIR.defaultBlockState(),Block.UPDATE_ALL_IMMEDIATE);
        return new ItemStack(Items.WATER_BUCKET);
    }
    @Override public Optional<SoundEvent> getPickupSound() {return Fluids.WATER.getPickupSound();}
}
