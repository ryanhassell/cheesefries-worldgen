package org.realisticworldgen.fabric;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.WeatheringCopper;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import org.jspecify.annotations.Nullable;
import org.realisticworldgen.fabric.ageing.AgeingRegistry;
import org.realisticworldgen.fabric.ageing.AgeingSet;

/** The existing pile item. On a building metal, salt acts on the clicked block before placement offsets the hit. */
final class SaltItem extends BlockItem {
    SaltItem(Block pile, Properties properties) {
        super(pile, properties);
    }

    // The item is constructed before the ageing sets. Resolve them only on first use, after registration.
    private static final class Patina {
        static final Map<Block, Block> STEPS = steps();

        private static Map<Block, Block> steps() {
            var steps = new HashMap<Block, Block>();
            for (var family : List.of(Blocks.COPPER_BLOCK, Blocks.CUT_COPPER, Blocks.CUT_COPPER_SLAB, Blocks.CUT_COPPER_STAIRS)) {
                family.waxed().forEach(block -> steps.put(block, block));
                var ages = family.weathering();
                ages.forEach(block -> steps.put(block, block == ages.oxidized() ? block : WeatheringCopper.getNext(block).orElse(block)));
            }
            for (var set : AgeingRegistry.sets()) {
                if (!set.metal().saltable()) continue;
                for (var entry : set.entries()) {
                    var block = entry.block();
                    steps.put(block, AgeingSet.nextBlock(block).orElse(block));
                }
            }
            return Map.copyOf(steps);
        }
    }

    /** Null delegates to pile placement. Waxed and last stages return themselves so a repeat never spends salt on a pile. */
    static @Nullable BlockState result(BlockState state) {
        var next = Patina.STEPS.get(state.getBlock());
        if (next == null) return null;
        return state.is(next) ? state : next.withPropertiesOf(state);
    }

    @Override public InteractionResult useOn(UseOnContext context) {
        var level = context.getLevel();
        var pos = context.getClickedPos();
        if (!level.isInWorldBounds(pos)) return InteractionResult.FAIL;
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null) return InteractionResult.FAIL;
        var state = chunk.getBlockState(pos);
        var next = result(state);
        if (next == null) return super.useOn(context);
        var player = context.getPlayer();
        var stack = context.getItemInHand();
        if (next == state || player == null || player.isSpectator() || !player.mayBuild()
                || player.level() != level || !level.mayInteract(player, pos)
                || stack.isEmpty() || !stack.is(this) || player.getItemInHand(context.getHand()) != stack)
            return InteractionResult.FAIL;
        if (!level.isClientSide()) {
            if (!level.setBlockAndUpdate(pos, next)) return InteractionResult.FAIL;
            stack.consume(1, player);
            level.gameEvent(GameEvent.BLOCK_CHANGE, pos, GameEvent.Context.of(player, next));
        }
        return InteractionResult.SUCCESS;
    }
}
