package org.realisticworldgen.fabric;

/** NO-12b. The one vanilla member {@code LeadSinkerMixin} names, written once as compile-time constants so the annotation uses
 *  these very strings and {@code LeadSinkerMixinTargetsTests} reads each off the 26.3 class. The mixin config is
 *  {@code required: true} with {@code defaultRequire: 1}: a wrong name here is a crash at launch. Outside the mixin package
 *  on purpose (Mixin refuses to load any class from a mixin package directly). */
public final class LeadSinkerTargets {
    private LeadSinkerTargets() {}
    public static final String OWNER="net.minecraft.world.entity.projectile.FishingHook";
    /** public int retrieve(ItemStack): the damage dealt to the rod; a fish is on when {@code nibble > 0} at its head. */
    public static final String RETRIEVE="retrieve(Lnet/minecraft/world/item/ItemStack;)I";
    public static final String NIBBLE="nibble";
}
