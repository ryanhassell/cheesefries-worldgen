package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.BrushableBlock;
import net.minecraft.world.level.block.entity.BlockEntityTypes;
import net.minecraft.world.level.block.entity.BrushableBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.PushReaction;

/** Solid rock. Only world generation supplies a find. No item, mining drop or default loot. */
public final class GreisenPocketBlock extends BrushableBlock {
    private static final Identifier ID=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"rock_pocket");

    GreisenPocketBlock(Block host) {
        super(host,SoundEvents.BRUSH_GRAVEL,SoundEvents.BRUSH_GRAVEL_COMPLETED,
                Properties.ofFullCopy(host).setId(ResourceKey.create(Registries.BLOCK,ID))
                        .noLootTable().pushReaction(PushReaction.IMMOVEABLE));
    }

    void register() {
        Registry.register(BuiltInRegistries.BLOCK,ID,this);
        // Standalone registry probes lack the Fabric mixin. Brushables.seed restores the
        // host if the block entity type does not support this block in a running world.
        try {((FabricBlockEntityType)BlockEntityTypes.BRUSHABLE_BLOCK).addValidBlock(this);}
        catch(AssertionError|LinkageError offline) { /* Same standalone bootstrap as AmberContent. */ }
    }

    @Override public void tick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        if(level.getBlockEntity(pos) instanceof BrushableBlockEntity pocket) pocket.checkReset(level);
    }

    @Override public void animateTick(BlockState state,Level level,BlockPos pos,RandomSource random) {
        // No falling dust beneath intact rock.
    }
}
