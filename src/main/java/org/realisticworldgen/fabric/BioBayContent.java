package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.core.particles.SimpleParticleType;
import net.fabricmc.fabric.api.particle.v1.FabricParticleTypes;
import net.fabricmc.fabric.api.event.player.UseItemCallback;

public final class BioBayContent {
    private BioBayContent() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    /** R212. A bottle of a bay's water with its plankton, taken in the dark ({@link BottledBioluminescenceItem}); sixteen to a
     *  stack as honey bottles are, and brewing gives its glass bottle back. */
    public static final BottledBioluminescenceItem BOTTLED_BIOLUMINESCENCE=new BottledBioluminescenceItem(new Item.Properties()
            .setId(ResourceKey.create(Registries.ITEM,id("bottled_bioluminescence"))).stacksTo(16).craftRemainder(Items.GLASS_BOTTLE));
    /** R212. The thrown bottle ({@link ThrownBioluminescence}), sized and tracked as vanilla's thrown bottles are. */
    public static final EntityType<ThrownBioluminescence> THROWN_BIOLUMINESCENCE=EntityType.Builder.<ThrownBioluminescence>of(ThrownBioluminescence::new,MobCategory.MISC)
            .noLootTable().sized(.25F,.25F).clientTrackingRange(4).updateInterval(10)
            .build(ResourceKey.create(Registries.ENTITY_TYPE,id("bottled_bioluminescence")));
    /** R212. A spark of the bay's light out of the water, where a bottle is shaken or breaks: the bioluminescence flash drawn
     *  in the air, falling a little and going out, by the client's BioluminescenceParticle. */
    public static final SimpleParticleType BIOLUMINESCENT_SPARK=FabricParticleTypes.simple();

    static void register() {
        Registry.register(BuiltInRegistries.ITEM,id("bottled_bioluminescence"),BOTTLED_BIOLUMINESCENCE);
        Registry.register(BuiltInRegistries.ENTITY_TYPE,id("bottled_bioluminescence"),THROWN_BIOLUMINESCENCE);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("bioluminescent_spark"),BIOLUMINESCENT_SPARK);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.INGREDIENTS).register(entries->entries.accept(BOTTLED_BIOLUMINESCENCE));
        UseItemCallback.EVENT.register(BottledBioluminescenceItem::fill);
        // Night Vision from an Awkward Potion: the one honest brew. Glowing is the glow worms' (R238).
        // 26.3 made brewing data-driven: the three mixes (potion, splash, lingering) are recipe JSON under
        // data/realistic_worldgen/recipe/brewing, where Fabric's removed FabricPotionBrewingBuilder used to put them.
    }
}
