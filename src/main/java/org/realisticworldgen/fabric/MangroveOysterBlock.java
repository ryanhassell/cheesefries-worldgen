package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.MultifaceBlock;

/** R212. Mangrove oysters: the crust of cupped oyster shells (Crassostrea rhizophorae, the mangrove oyster) and barnacles that
 *  grows on red mangrove prop roots where they stand in a bay's water, at the waterline and a little under it, and a little
 *  above it where the waves wet the root. Nothing vanilla is honest for it: a nautilus shell is one loose shell, coral grows
 *  on a reef floor, and glow lichen is a lichen that lights. So it is its own block, laid face by face like glow lichen
 *  (vanilla's multiface block, without the spreading) and waterlogged where it is under water. It breaks at once, gives
 *  itself to shears or silk touch a face at a time, and otherwise leaves nothing: the shells break with the crust. It makes
 *  no light; the bay's glow needs the dark. */
public final class MangroveOysterBlock extends MultifaceBlock {
    public MangroveOysterBlock(Properties properties) {super(properties);}
}
