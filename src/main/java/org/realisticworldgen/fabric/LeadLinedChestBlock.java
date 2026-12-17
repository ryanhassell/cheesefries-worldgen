package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/** NO-12a. A full cube that opens a 27-slot chest menu. Drawn as three typed tiles on {@code cube_bottom_top}: there is no chest entity
 *  model and no custom 3D model (full blocks only). It is "lined with lead" and does nothing else yet; NO-13's radiation reads that. */
public final class LeadLinedChestBlock extends BaseEntityBlock {
    public LeadLinedChestBlock(Properties properties) {super(properties);}

    @Override public BlockEntity newBlockEntity(BlockPos pos,BlockState state) {return new LeadLinedChestBlockEntity(pos,state);}

    @Override protected InteractionResult useWithoutItem(BlockState state,Level level,BlockPos pos,Player player,BlockHitResult hit) {
        if(level.isClientSide()) return InteractionResult.SUCCESS;
        if(level.getBlockEntity(pos) instanceof LeadLinedChestBlockEntity chest) player.openMenu(chest);
        return InteractionResult.CONSUME;
    }
    /** NO-12c, the shulker box's rule ({@code ShulkerBoxBlock.playerWillDestroy}). In creative the block's loot table is not run
     *  ({@code Player.preventsBlockDrops}), so a filled chest would lose everything; instead a non-empty one drops its item carrying the
     *  contents. An empty one drops nothing in creative, as vanilla's does. Otherwise the loot table is unpacked for the player. */
    @Override public BlockState playerWillDestroy(Level level,BlockPos pos,BlockState state,Player player) {
        if(level.getBlockEntity(pos) instanceof LeadLinedChestBlockEntity chest) {
            ItemStack drop=creativeDrop(state,chest);
            if(!level.isClientSide()&&player.preventsBlockDrops()&&!drop.isEmpty()) {
                ItemEntity entity=new ItemEntity(level,pos.getX()+0.5,pos.getY()+0.5,pos.getZ()+0.5,drop);
                entity.setDefaultPickUpDelay();
                level.addFreshEntity(entity);
            } else chest.unpackLootTable(player);
        }
        return super.playerWillDestroy(level,pos,state,player);
    }
    /** The item a creative player's break drops: the chest with its contents (vanilla: a new ItemStack of the block, then
     *  {@code applyComponents(blockEntity.collectComponents())}), or EMPTY when the chest holds nothing. */
    public static ItemStack creativeDrop(BlockState state,LeadLinedChestBlockEntity chest) {
        if(chest.isEmpty()) return ItemStack.EMPTY;
        ItemStack stack=new ItemStack(state.getBlock());
        stack.applyComponents(chest.collectComponents());
        return stack;
    }
    @Override protected void affectNeighborsAfterRemoval(BlockState state,ServerLevel level,BlockPos pos,boolean movedByPiston) {
        Containers.updateNeighboursAfterDestroy(state,level,pos);
    }
    @Override protected boolean hasAnalogOutputSignal(BlockState state) {return true;}
    @Override protected int getAnalogOutputSignal(BlockState state,Level level,BlockPos pos,Direction direction) {
        return AbstractContainerMenu.getRedstoneSignalFromBlockEntity(level.getBlockEntity(pos));
    }
}
