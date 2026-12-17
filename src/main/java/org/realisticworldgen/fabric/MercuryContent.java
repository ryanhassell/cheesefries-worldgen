package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.fabricmc.fabric.api.particle.v1.FabricParticleTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.dispenser.BlockSource;
import net.minecraft.core.dispenser.DefaultDispenseItemBehavior;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.BlockHitResult;

/** Registry owner for mercury's native source/flowing fluid pair, liquid block and bucket. */
public final class MercuryContent {
    public static final Identifier MERCURY_ID=id("mercury"),
            FLOWING_MERCURY_ID=id("flowing_mercury"),MERCURY_BLOCK_ID=id("mercury"),
            MERCURY_BUCKET_ID=id("mercury_bucket");
    public static final MercuryFluid.Source MERCURY=new MercuryFluid.Source();
    public static final MercuryFluid.Flowing FLOWING_MERCURY=new MercuryFluid.Flowing();
    public static final MercuryLiquidBlock MERCURY_BLOCK=new MercuryLiquidBlock(MERCURY,
            BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,MERCURY_BLOCK_ID))
                    .mapColor(MapColor.METAL).replaceable().noCollision().strength(100).noLootTable().liquid());
    public static final BucketItem MERCURY_BUCKET=new SafeMercuryBucketItem(MERCURY,
            new Item.Properties().setId(ResourceKey.create(Registries.ITEM,MERCURY_BUCKET_ID))
                    .craftRemainder(Items.BUCKET).stacksTo(1));

    /** Quicksilver Caves materials (design MERCURY-CAVES.md 3.3). All three are hard as vanilla cinnabar (its own hardness and
     *  blast resistance, read from {@link Blocks#CINNABAR}), ring like it, need any pickaxe to drop and drop themselves. */
    public static final Block VERMILION_CRUST=material("vermilion_crust",MapColor.COLOR_RED,false);
    public static final QuicksilverCinnabarBlock QUICKSILVER_CINNABAR=(QuicksilverCinnabarBlock)material("quicksilver_cinnabar",MapColor.COLOR_RED,true);
    public static final Block BLEACHED_ROCK=material("bleached_rock",MapColor.TERRACOTTA_WHITE,false);

    // MC-8 (Quicksilver Caves decoration sprites). The cluster and the spray have items and drop themselves; the drip and the beads are
    // pictures with neither (placed by worldgen and /setblock only).
    public static final Identifier CINNABAR_CLUSTER_ID=id("cinnabar_cluster"),STIBNITE_SPRAY_ID=id("stibnite_spray"),
            QUICKSILVER_DRIP_ID=id("quicksilver_drip"),QUICKSILVER_BEADS_ID=id("quicksilver_beads"),
            QUICKSILVER_DROP_ID=id("quicksilver_drop"),QUICKSILVER_SPLASH_ID=id("quicksilver_splash");
    /** Stout dark-red cinnabar crystals on a face of the cave. No light: cinnabar does not glow. */
    public static final MineralClusterBlock CINNABAR_CLUSTER=new MineralClusterBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,CINNABAR_CLUSTER_ID)).mapColor(MapColor.COLOR_RED).forceSolidOn().noOcclusion()
            .sound(SoundType.AMETHYST_CLUSTER).strength(.4F).pushReaction(PushReaction.POPPED));
    /** A fan of lead-grey stibnite needles on a floor or roof. */
    public static final StibniteSprayBlock STIBNITE_SPRAY=new StibniteSprayBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,STIBNITE_SPRAY_ID)).mapColor(MapColor.COLOR_GRAY).forceSolidOn().noOcclusion()
            .sound(SoundType.CALCITE).strength(.3F).pushReaction(PushReaction.POPPED));
    /** The hanging bead that lets quicksilver drops go. No item, no loot, no collision. */
    public static final QuicksilverDripBlock QUICKSILVER_DRIP=new QuicksilverDripBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,QUICKSILVER_DRIP_ID)).mapColor(MapColor.METAL).noCollision().noOcclusion().instabreak()
            .sound(SoundType.CALCITE).pushReaction(PushReaction.POPPED).noLootTable());
    /** The flat film of beads on a floor. No item, no loot, no collision. */
    public static final QuicksilverBeadsBlock QUICKSILVER_BEADS=new QuicksilverBeadsBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,QUICKSILVER_BEADS_ID)).mapColor(MapColor.METAL).noCollision().noOcclusion().instabreak()
            .replaceable().sound(SoundType.CALCITE).pushReaction(PushReaction.POPPED).noLootTable());
    public static final BlockItem CINNABAR_CLUSTER_ITEM=new BlockItem(CINNABAR_CLUSTER,
            new Item.Properties().setId(ResourceKey.create(Registries.ITEM,CINNABAR_CLUSTER_ID)).useBlockDescriptionPrefix());
    public static final BlockItem STIBNITE_SPRAY_ITEM=new BlockItem(STIBNITE_SPRAY,
            new Item.Properties().setId(ResourceKey.create(Registries.ITEM,STIBNITE_SPRAY_ID)).useBlockDescriptionPrefix());
    /** The falling drop and the splash where it lands, drawn by the client's QuicksilverDropParticle. */
    public static final SimpleParticleType QUICKSILVER_DROP=FabricParticleTypes.simple(),QUICKSILVER_SPLASH=FabricParticleTypes.simple();

    private MercuryContent() {}

    private static Block material(String name,MapColor color,boolean glint) {
        var props=BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id(name))).mapColor(color)
                .sound(SoundType.CINNABAR).instrument(NoteBlockInstrument.BASEDRUM).requiresCorrectToolForDrops()
                .strength(Blocks.CINNABAR.defaultDestroyTime(),Blocks.CINNABAR.getExplosionResistance());
        return glint?new QuicksilverCinnabarBlock(props):new Block(props);
    }
    private static BlockItem blockItem(String name,Block block) {
        Registry.register(BuiltInRegistries.BLOCK,id(name),block);
        var item=new BlockItem(block,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id(name))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id(name),item);item.registerBlocks(Item.BY_BLOCK,item);
        return item;
    }

    public static void register() {
        Registry.register(BuiltInRegistries.FLUID,MERCURY_ID,MERCURY);
        Registry.register(BuiltInRegistries.FLUID,FLOWING_MERCURY_ID,FLOWING_MERCURY);
        Registry.register(BuiltInRegistries.BLOCK,MERCURY_BLOCK_ID,MERCURY_BLOCK);
        Registry.register(BuiltInRegistries.ITEM,MERCURY_BUCKET_ID,MERCURY_BUCKET);
        // Vanilla's filled-bucket behavior is registered against a fixed built-in item list, not by interface type.
        DispenserBlock.registerBehavior(MERCURY_BUCKET,new DefaultDispenseItemBehavior() {
            @Override protected ItemStack execute(BlockSource source,ItemStack stack) {
                BlockPos target=source.pos().relative(source.state().getValue(DispenserBlock.FACING));
                if(MERCURY_BUCKET.emptyContents(null,source.level(),target,null)) {
                    MERCURY_BUCKET.checkExtraContent(null,source.level(),stack,target);
                    return consumeWithRemainder(source,stack,new ItemStack(Items.BUCKET));
                }
                return super.execute(source,stack);
            }
        });
        var crust=blockItem("vermilion_crust",VERMILION_CRUST);
        var cinnabar=blockItem("quicksilver_cinnabar",QUICKSILVER_CINNABAR);
        var bleached=blockItem("bleached_rock",BLEACHED_ROCK);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->{
            entries.accept(crust);entries.accept(cinnabar);entries.accept(bleached);
        });
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.TOOLS_AND_UTILITIES)
                .register(entries->entries.accept(MERCURY_BUCKET));
        Registry.register(BuiltInRegistries.BLOCK,CINNABAR_CLUSTER_ID,CINNABAR_CLUSTER);
        Registry.register(BuiltInRegistries.BLOCK,STIBNITE_SPRAY_ID,STIBNITE_SPRAY);
        Registry.register(BuiltInRegistries.BLOCK,QUICKSILVER_DRIP_ID,QUICKSILVER_DRIP);
        Registry.register(BuiltInRegistries.BLOCK,QUICKSILVER_BEADS_ID,QUICKSILVER_BEADS);
        Registry.register(BuiltInRegistries.ITEM,CINNABAR_CLUSTER_ID,CINNABAR_CLUSTER_ITEM);
        CINNABAR_CLUSTER_ITEM.registerBlocks(Item.BY_BLOCK,CINNABAR_CLUSTER_ITEM);
        Registry.register(BuiltInRegistries.ITEM,STIBNITE_SPRAY_ID,STIBNITE_SPRAY_ITEM);
        STIBNITE_SPRAY_ITEM.registerBlocks(Item.BY_BLOCK,STIBNITE_SPRAY_ITEM);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,QUICKSILVER_DROP_ID,QUICKSILVER_DROP);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE,QUICKSILVER_SPLASH_ID,QUICKSILVER_SPLASH);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS)
                .register(entries->{entries.accept(CINNABAR_CLUSTER_ITEM);entries.accept(STIBNITE_SPRAY_ITEM);});
    }

    /** Exact source block used by enclosed mercury-cave basin decoration. */
    public static BlockState sourceBlockState(){return MERCURY_BLOCK.defaultBlockState();}

    /** True for quicksilver, still or flowing: the one test the drop's landing uses (the fluid's own {@link MercuryFluid#isSame}). */
    public static boolean isQuicksilver(FluidState state){return !state.isEmpty()&&MERCURY.isSame(state.getType());}

    /** Bucket placement shares the fluid's non-destructive rule: only an actually empty block may receive mercury. */
    static boolean bucketTargetIsEmpty(BlockState state){return state.isAir();}

    private static Identifier id(String path){return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    /** Keeps native BucketItem/dispenser behavior while refusing to erase plants, blocks, water or lava. */
    private static final class SafeMercuryBucketItem extends BucketItem {
        private SafeMercuryBucketItem(MercuryFluid fluid,Properties properties){super(fluid,properties);}
        @Override public boolean emptyContents(LivingEntity source,Level level,BlockPos pos,BlockHitResult hit) {
            return bucketTargetIsEmpty(level.getBlockState(pos))&&super.emptyContents(source,level,pos,hit);
        }
    }
}
