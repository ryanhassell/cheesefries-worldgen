package org.realisticworldgen.fabric;

import net.minecraft.commands.arguments.BooleanArgument;
import com.mojang.serialization.Codec;
import net.fabricmc.fabric.api.particle.v1.FabricParticleTypes;
import net.minecraft.core.Registry;
import net.minecraft.core.particles.ColorParticleOption;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.gamerules.GameRuleCategory;
import net.minecraft.world.level.gamerules.GameRuleType;
import net.minecraft.world.level.gamerules.GameRuleTypeVisitor;
import org.realisticworldgen.fabric.mob.SalmonRunGoal;

/**
 * RIVER-LIFE registry hub (RL-4 scaffold). One register() with three labelled sections, called once from
 * WorldgenContent.register(). The sections fill in as their tasks land: FLOW (particle rapid_spray, game rules
 * river_current_strength and river_danger), ROCKS (damage type river_rocks, block tags river_bump_blocks and
 * beaver_shy_of), LIFE (particle river_leaf, game rule beaver_forestry, data component lodge_residents, attachment
 * run_fish, blocks river_algae and rock_moss). The river_current_strength and river_danger rules (RL-43) and the
 * beaver_forestry rule (RL-9a) are registered so far, with river_leaf (RL-12) and rapid_spray (RL-24).
 */
public final class RiverLifeContent {
    // ---------------------------------------------------------------- FLOW (RL-43)

    /** RL-43: scales the push only (0 to 3, default 1). Registered through Fabric's GameRuleBuilder.buildAndRegister from
     *  register(), never at class initialisation: the builder needs Fabric's game-rule mixin, so a unit-test bootstrap (no
     *  Fabric Loader) must still be able to load this class for its particle type. Null until register() has run, and
     *  stays null when the mixin is absent; the readers in RiverFlowRules then answer the defaults. */
    public static volatile GameRule<Double> RIVER_CURRENT_STRENGTH;
    /** RL-43: switches the weaker stroke, pull-under, dunks and rock bumps together (default true). Same lifecycle. */
    public static volatile GameRule<Boolean> RIVER_DANGER;

    // ---------------------------------------------------------------- LIFE (RL-9a)

    /** realistic_worldgen:beaver_forestry (RIVER-LIFE 3.11). On by default; false stops beavers FELLING and STRIPPING trees
     *  and nothing else (repairs still use listed wood). minecraft:mob_griefing is the separate switch that stops every
     *  beaver block write. A plain boolean rule built with the constructor vanilla's own registerBoolean uses
     *  (javap GameRules.registerBoolean), so it needs no Fabric API. Building it touches no registry; only register()
     *  does. */
    public static final GameRule<Boolean> BEAVER_FORESTRY=new GameRule<>(GameRuleCategory.MOBS,GameRuleType.BOOL,
            BooleanArgument.INSTANCE,GameRuleTypeVisitor::visitBoolean,Codec.BOOL,flag->flag?1:0,true,FeatureFlagSet.of());

    /** RL-24. Common registry identity only. Rapid puffs are emitted entirely on the client. */
    public static final SimpleParticleType RAPID_SPRAY=FabricParticleTypes.simple();

    /** RL-12: a leaf on the river. Typed like vanilla's tinted leaves; the option's alpha byte picks the sprite family. */
    public static final ParticleType<ColorParticleOption> RIVER_LEAF=
            FabricParticleTypes.complex(ColorParticleOption::codec,ColorParticleOption::streamCodec);

    /** RL-37a: the two dressing blocks of a river's rocks. Held in their own class so that building them (which needs the
     *  game's sound and block bootstrap) happens on first use and never when a test only needs the particle type above. */
    public static final class Dressing {
        /** Algae on the faces of a rock standing in water: a waterlogged multiface film, no collision, breaks at once. */
        public static final RiverAlgaeBlock RIVER_ALGAE=new RiverAlgaeBlock(BlockBehaviour.Properties.of()
                .setId(ResourceKey.create(Registries.BLOCK,id("river_algae"))).mapColor(MapColor.PLANT)
                .sound(BlockSoundSets.WET_GRASS).noCollision().noOcclusion().strength(.2F).pushReaction(PushReaction.POPPED));
        /** Dry moss on the vertical faces of a rock above the water. */
        public static final RockMossBlock ROCK_MOSS=new RockMossBlock(BlockBehaviour.Properties.of()
                .setId(ResourceKey.create(Registries.BLOCK,id("rock_moss"))).mapColor(MapColor.GRASS)
                .sound(BlockSoundSets.MOSS_CARPET).noCollision().noOcclusion().strength(.2F).pushReaction(PushReaction.POPPED));

        private Dressing() {}
    }

    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    private static void registerBlockItem(String name,Block block) {
        Registry.register(BuiltInRegistries.BLOCK,id(name),block);
        var item=new BlockItem(block,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id(name))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id(name),item);
        item.registerBlocks(Item.BY_BLOCK,item);
    }

    private RiverLifeContent() {
    }

    static void register() {
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,id("rapid_spray"),RAPID_SPRAY);
        registerFlowRules();
        RiverFlowRules.register();
        // ROCKS: the rock damage type and the rock and beaver tags. Filled in by the ROCKS tasks. RL-37a: the algae and moss
        // films (laid by RL-37b; nothing places them yet).
        registerBlockItem("river_algae",Dressing.RIVER_ALGAE);
        registerBlockItem("rock_moss",Dressing.ROCK_MOSS);
        // LIFE: leaves, duckweed, lodges and salmon keys. Filled in by the LIFE tasks.
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"river_leaf"),RIVER_LEAF);
        Registry.register(BuiltInRegistries.GAME_RULE,Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"beaver_forestry"),
                BEAVER_FORESTRY);
        // RL-20: a salmon whose run goal is active feels the whole river (k = 1, C15): it is the fish that swims up it, and
        // SalmonSwim adds its own thrust to exactly that push. Every other fish keeps the aquatic fallback (NaN: no opinion).
        RiverEntityCurrent.registerCoupling(entity->SalmonRunGoal.running(entity)?runSalmonCoupling():Double.NaN);
    }

    /** The coupling of a running salmon (C15). */
    static double runSalmonCoupling() {return org.realisticworldgen.fabric.mob.SalmonSwim.K;}

    /** Builds and registers the two river game rules. A ClassCastException here means Fabric's game-rule mixin is not
     *  applied (a plain unit-test bootstrap); in a running game it is, so this never fires there. */
    private static void registerFlowRules() {
        try {
            RIVER_CURRENT_STRENGTH=RiverFlowRules.strengthRule()
                    .buildAndRegister(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,RiverFlowRules.STRENGTH_PATH));
            RIVER_DANGER=RiverFlowRules.dangerRule()
                    .buildAndRegister(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,RiverFlowRules.DANGER_PATH));
        } catch(ClassCastException noFabricRuleMixin) {
            RIVER_CURRENT_STRENGTH=null;
            RIVER_DANGER=null;
            org.slf4j.LoggerFactory.getLogger("realistic_worldgen").error(
                    "River game rules not registered: Fabric's game-rule mixin is not applied (defaults apply)",noFabricRuleMixin);
        }
    }
}
