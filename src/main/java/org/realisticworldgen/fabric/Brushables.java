package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.BrushableBlock;
import net.minecraft.world.level.block.entity.BlockEntityTypes;
import net.minecraft.world.level.block.entity.BrushableBlockEntity;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.storage.loot.LootTable;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Brushable blocks laid into a chunk that is still being generated, given the block entity that holds their loot.
 *
 *  A {@code ProtoChunk} makes no block entity for a block set into it ({@code setBlockState} writes the section, the lighting and
 *  the heightmaps and nothing else; {@code getBlockEntity} is a plain map lookup), so a generator that laid suspicious gravel or
 *  suspicious peat and then asked the chunk for its entity got null, set no loot table, and the game later made a fresh entity
 *  with no table, which brushes to nothing. The beaver lodge says the same at {@code PlanetChunkGenerator.buildBeaverColonies};
 *  this is that fix for brushables: the entity is made here, given its table and seed, and goes into the world with the chunk.
 *
 *  A block the vanilla entity type refuses ({@code BlockEntityType.isValid}: a brushable of this mod whose valid-block hook did not
 *  run) would throw {@code IllegalStateException} from the {@code BlockEntity} constructor and abort the whole chunk, so it is
 *  checked first and the block is put back to the host it was made from. */
final class Brushables {
    private Brushables() {}
    private static final Set<String> REPORTED=ConcurrentHashMap.newKeySet();

    /** Gives the brushable block at {@code pos} its loot table and seed. A block that is not a brushable is left alone; a brushable
     *  the entity type does not accept is replaced by the block it turns into (its host), and reported once per block id. */
    static void seed(ChunkAccess chunk,BlockPos pos,ResourceKey<LootTable> key,long seed) {
        var state=chunk.getBlockState(pos);
        if(!(state.getBlock() instanceof BrushableBlock brushable)) {
            report(state.getBlock(),"is not a brushable block, so it has no loot table");
            return;
        }
        if(!BlockEntityTypes.BRUSHABLE_BLOCK.isValid(state)) {
            report(state.getBlock(),"is refused by the brushable block entity type; its host block is laid instead");
            chunk.setBlockState(pos,brushable.getTurnsInto().defaultBlockState());
            return;
        }
        var at=pos.immutable();
        var entity=chunk.getBlockEntity(at) instanceof BrushableBlockEntity existing?existing:new BrushableBlockEntity(at,state);
        entity.setLootTable(key,seed);
        chunk.setBlockEntity(entity);
    }

    private static void report(net.minecraft.world.level.block.Block block,String what) {
        var id=net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(block).toString();
        if(REPORTED.add(id)) RealisticWorldgen.LOGGER.warn("Brushables: {} {}",id,what);
    }
}
