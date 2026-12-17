package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LevelEvent;
import net.minecraft.world.level.block.SpeleothemBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SpeleothemThickness;

/** R210, and the cold country's icicles ({@link IcicleDecoration}). An icicle: water frozen as it dripped, hanging from a
 *  roof, an overhang or the lip of a frozen fall, or standing where the drips land.
 *
 *  Nothing vanilla is honest for it. Pointed dripstone has the form but is the wrong material, calcite grown over
 *  centuries, grey and opaque; an icicle is clear ice grown in a winter, blue where it is thickest. A column of ice
 *  blocks is a metre square, where an icicle is fingers to a forearm thick. So it is its own block -- but built on
 *  26.3's own speleothem, the abstract block pointed dripstone and the sulfur spike share, so it has their states
 *  exactly: {@code vertical_direction} (down from a roof, or turned up from a floor), {@code thickness} (base, middle,
 *  frustum, tip, and tip_merge where an icicle meets the ice stalagmite under it) and {@code waterlogged}; their shapes
 *  and their offset; and their behaviour when what holds it goes. It is tagged {@code minecraft:speleothems}, which is
 *  how that block knows a segment of its own kind to hang from. It is not a dripstone: it drips into no cauldron, turns
 *  no mud to clay and GROWS from nothing ({@link #canGrow}) -- an icicle's length is the winter that made it.
 *
 *  It NEVER FLOATS. A segment needs what it froze onto -- the rock or ice over it, or the segment over it (under it,
 *  pointing up) -- and when that goes, the icicle comes down with everything hanging from it, as a dripstone's
 *  stalactite does, and SHATTERS where it lands ({@link #tick}): a falling icicle hurts what it lands on and leaves
 *  nothing but its breaking, never an item, because ice gives itself only to silk touch. An ice stalagmite whose floor
 *  goes simply breaks. Like ice it melts by a bright lamp (block light over eleven), to nothing: an icicle holds too
 *  little water to leave a source block. */
public final class IcicleBlock extends SpeleothemBlock {
    /** How hard a falling icicle hits, per block fallen for each segment, and at most: well under a dripstone's (1 and
     *  40), since an icicle is hollow-light ice rather than stone. */
    static final float DAMAGE_PER_BLOCK=.5F;
    static final int DAMAGE_MAX=12;

    public IcicleBlock(Properties properties) {super(Blocks.ICE.defaultBlockState(),properties);}

    /** The segment {@code index} blocks from an icicle's root in one {@code length} long, as 26.3's speleothem names its
     *  own when it is placed or updated: the point, the taper over it, the broad root at the rock, and the shaft between.
     *  A generator that lays these is laying what the block itself would settle to. */
    public static SpeleothemThickness thickness(int index,int length) {
        return index>=length-1?SpeleothemThickness.TIP:index==length-2?SpeleothemThickness.FRUSTUM
                :index==0?SpeleothemThickness.BASE:SpeleothemThickness.MIDDLE;
    }
    /** One segment pointing down (hanging) or up (standing). */
    public BlockState segment(Direction pointing,SpeleothemThickness thickness) {
        return defaultBlockState().setValue(TIP_DIRECTION,pointing).setValue(THICKNESS,thickness).setValue(WATERLOGGED,Boolean.FALSE);
    }

    @Override protected int getStalactiteLandingSound() {return LevelEvent.SOUND_POINTED_DRIPSTONE_LAND;}
    /** An icicle does not lengthen on a random tick: nothing here knows whether a thaw is dripping over it. */
    @Override protected boolean canGrow(LevelReader level,BlockPos pos) {return false;}
    /** Melts by a bright lamp, as ice does; and nothing else. */
    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        if(level.getBrightness(LightLayer.BLOCK,pos)>11) level.removeBlock(pos,false);
    }
    /** What happens when the hold has gone (the tick the speleothem schedules): a stalagmite breaks where it stands; a
     *  hanging icicle falls whole -- this segment and every one hanging under it -- as entities that shatter where they
     *  land and drop nothing, the point hurting what it lands on. If the hold came back before the tick, nothing. */
    @Override protected void tick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        if(state.canSurvive(level,pos)) return;
        if(state.getValue(TIP_DIRECTION)==Direction.UP) {level.destroyBlock(pos,false);return;}
        var at=pos.mutable();var here=state;int length=0;
        while(here.is(this)&&here.getValue(TIP_DIRECTION)==Direction.DOWN) {
            var falling=FallingBlockEntity.fall(level,at,here);
            falling.dropItem=false;falling.disableDrop();
            length++;
            var thickness=here.getValue(THICKNESS);
            if(thickness==SpeleothemThickness.TIP||thickness==SpeleothemThickness.TIP_MERGE) {
                falling.setHurtsEntities(DAMAGE_PER_BLOCK*length,DAMAGE_MAX);
                break;
            }
            at.move(Direction.DOWN);here=level.getBlockState(at);
        }
    }
    /** Where a falling icicle lands it breaks: the sound and the shards of breaking ice. */
    @Override public void onBrokenAfterFall(Level level,BlockPos pos,FallingBlockEntity entity) {
        if(!entity.isSilent()) level.levelEvent(LevelEvent.PARTICLES_DESTROY_BLOCK,pos,Block.getId(entity.getBlockState()));
    }
}
