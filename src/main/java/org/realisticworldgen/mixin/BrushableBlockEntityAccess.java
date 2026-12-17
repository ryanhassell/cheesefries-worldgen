package org.realisticworldgen.mixin;

import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.entity.BrushableBlockEntity;
import net.minecraft.world.level.storage.loot.LootTable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * GOLD-PANNING 2.2: reads the private loot table and seed of a gilded (brushable) block entity. The entity has no getter for either
 * (javap: {@code lootTable}, {@code lootTableSeed} private, {@code getItem()} public), and a pan must roll the SAME table with the SAME
 * seed a brush would, so that panning a gilded block gives exactly the find brushing it would have (no reroll exploit).
 */
@Mixin(BrushableBlockEntity.class)
public interface BrushableBlockEntityAccess {
    /** The table the entity still has to unpack, or null once a brush has unpacked it into {@code getItem()}. */
    @Accessor("lootTable") ResourceKey<LootTable> realisticWorldgen$lootTable();
    @Accessor("lootTableSeed") long realisticWorldgen$lootTableSeed();
}
