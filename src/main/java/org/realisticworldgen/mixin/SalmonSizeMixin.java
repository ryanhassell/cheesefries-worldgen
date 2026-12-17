package org.realisticworldgen.mixin;

import net.minecraft.world.entity.animal.fish.Salmon;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** R397, R335. One door onto a private setter, and nothing else at all.
 *
 *  Vanilla's salmon already has three sizes and chooses between them at spawn; R397's FRY are the smallest of them,
 *  and R335 forbids a second copy of the mob to get one. {@code Salmon.setVariant} is private, so this opens it --
 *  an {@code @Invoker} and not an injection: no callback, no target method body, nothing that another mod touching
 *  the salmon can collide with, and nothing that can change behaviour on its own.
 *
 *  What uses it is {@link org.realisticworldgen.fabric.mob.FryGoal#makeFry}, once, on the tick a redd hatches. */
@Mixin(Salmon.class)
public interface SalmonSizeMixin {
    @Invoker("setVariant") void realisticWorldgen$size(Salmon.Variant variant);
}
