package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BrushableBlock;
import net.minecraft.world.level.block.entity.BlockEntityTypes;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.BlockHitResult;

/** A river sign left by the diamond wash. No BlockItem, no pan roll and no extra draw on first touch. */
final class DiamondGravelBlock extends BrushableBlock {
    static final Identifier ID=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"diamond_gravel");
    static final BooleanProperty RICH=BooleanProperty.create("rich");
    static final DiamondGravelBlock BLOCK=new DiamondGravelBlock();

    private DiamondGravelBlock() {
        super(Blocks.GRAVEL,SoundEvents.BRUSH_GRAVEL,SoundEvents.BRUSH_GRAVEL_COMPLETED,
                Properties.ofFullCopy(Blocks.SUSPICIOUS_GRAVEL).setId(ResourceKey.create(Registries.BLOCK,ID)).noLootTable());
        registerDefaultState(defaultBlockState().setValue(RICH,false));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(RICH);
    }

    static void register() {
        Registry.register(BuiltInRegistries.BLOCK,ID,BLOCK);
        // Same brushable entity and reset/fall rules as the old gravel. Brushables.seed supplies the table and seed.
        try {((FabricBlockEntityType)BlockEntityTypes.BRUSHABLE_BLOCK).addValidBlock(BLOCK);}
        catch(AssertionError|LinkageError offline) {/* no Fabric mixins in the standalone registry fixture */}
    }

    static Component compare(BlockState state) {
        return Component.translatable("message."+RealisticWorldgen.ID+".diamond_gravel."
                +(state.getValue(RICH)?"rich":"lean"));
    }

    // Garnet is a colour reference, never proof of provenance. Read only the visible tier before brushing.
    @Override protected InteractionResult useItemOn(ItemStack stack,BlockState state,Level level,BlockPos pos,
                                                    Player player,InteractionHand hand,BlockHitResult hit) {
        if(hand!=InteractionHand.MAIN_HAND||!stack.is(NewOreItems.GARNET))
            return super.useItemOn(stack,state,level,pos,player,hand,hit);
        if(player instanceof ServerPlayer server&&!server.isSpectator()&&!server.getCooldowns().isOnCooldown(stack)
                &&HandLensItem.sees(pos,server.pick(server.blockInteractionRange(),1f,false))) {
            server.sendOverlayMessage(compare(state));
            server.getCooldowns().addCooldown(stack,10);
        }
        return InteractionResult.SUCCESS;
    }
}
