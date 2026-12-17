package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BoneMealItem;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;

/** R297. Guano in the hand: a block a player can put back, and a FERTILISER.
 *
 *  R297's last clause is "which is gathered as a fertiliser", so the item has to do the thing bone meal does -- and
 *  the honest way to have that is to CALL bone meal's own growth, not to write a second one. Vanilla's
 *  {@link BoneMealItem#growCrop} is a public static; it knows about every plant in the game and every plant a mod
 *  adds through the same interfaces, and a reimplementation here would be a second thing to keep in step for no gain
 *  a player could ever see.
 *
 *  THE ORDER IS "FERTILISE FIRST, PLACE SECOND", which is the only part of this worth a decision. A player standing
 *  in a field with a stack of guano is far more often pointing at a sapling than at the ground beside it, and a
 *  fertiliser that placed a block whenever the click missed a plant by a texel would be infuriating. So the growth is
 *  tried first and the placement is what happens when there was nothing there to grow. */
public final class GuanoItem extends BlockItem {
    public GuanoItem(Block block,Properties properties) {super(block,properties);}

    @Override public InteractionResult useOn(UseOnContext context) {
        var level=context.getLevel();
        BlockPos at=context.getClickedPos();
        var stack=context.getItemInHand();
        if(BoneMealItem.growCrop(stack,level,at)) {
            if(!level.isClientSide()) {
                level.levelEvent(1505,at,15);
                return InteractionResult.SUCCESS_SERVER;
            }
            return InteractionResult.SUCCESS;
        }
        return super.useOn(context);
    }
}
