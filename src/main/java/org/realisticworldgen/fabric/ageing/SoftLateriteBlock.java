package org.realisticworldgen.fabric.ageing;

import java.util.Optional;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;

/**
 * MU-5. The cut brick dries into a plain full block. Its single forward step
 * stays out of the metal tables, which also provide waxing and scraping.
 * Natural laterite and the hard shapes do not use this class.
 */
final class SoftLateriteBlock extends AgeingFullBlock<LateriteAge> {
    private final BlockState hardened;

    SoftLateriteBlock(Block hardBrick, BlockBehaviour.Properties properties) {
        super(AgeingMetals.LATERITE, LateriteAge.SOFT, properties);
        hardened = hardBrick.defaultBlockState();
    }

    @Override
    protected boolean isRandomlyTicking(BlockState state) {
        // Every soft brick has a successor, independent of the metal lookup.
        return true;
    }

    @Override
    public Optional<BlockState> getNext(BlockState state) {
        return state.is(this) ? Optional.of(hardened) : Optional.empty();
    }
}
