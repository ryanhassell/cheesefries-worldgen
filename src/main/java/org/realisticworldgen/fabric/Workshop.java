package org.realisticworldgen.fabric;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.*;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.WoodType;
import net.minecraft.world.phys.BlockHitResult;

/** Saw a whole log directly, retaining its bark. No changes to vanilla plank or stonecutting recipes. */
public final class Workshop {
    private Workshop() {}

    static Identifier id(String name) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,name);}
    private static BlockBehaviour.Properties copy(Block block,String name) {
        return BlockBehaviour.Properties.ofFullCopy(block).setId(ResourceKey.create(Registries.BLOCK,id(name)));
    }

    public static final Block CUTTER=new Woodcutter();
    public static final Block KILN=new KilnBlock();
    static final BlockEntityType<Kiln> KILN_TYPE=new BlockEntityType<>(Kiln::new,Set.of(KILN));
    public static final MenuType<WoodcutterMenu> CUTTING=new MenuType<>(WoodcutterMenu::new,FeatureFlags.VANILLA_SET);
    public static final MenuType<KilnMenu> FIRING=new MenuType<>(KilnMenu::new,FeatureFlags.VANILLA_SET);

    record Cut(Block block,int amount) {
        ItemStack stack() {return new ItemStack(block,amount);}
    }
    private static final Map<Item,List<Cut>> CUTS=new LinkedHashMap<>();
    static List<Cut> cuts(ItemStack stack) {return CUTS.getOrDefault(stack.getItem(),List.of());}

    static void register() {
        registerBlock("woodcutter",CUTTER);
        registerBlock("kiln",KILN);
        Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE,id("kiln"),KILN_TYPE);
        Registry.register(BuiltInRegistries.MENU,id("woodcutter"),CUTTING);
        Registry.register(BuiltInRegistries.MENU,id("kiln"),FIRING);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.FUNCTIONAL_BLOCKS).register(tab->{
            tab.accept(CUTTER);tab.accept(KILN);
        });
        family("oak",WoodType.OAK,Blocks.OAK_LOG,Blocks.OAK_WOOD);
        family("spruce",WoodType.SPRUCE,Blocks.SPRUCE_LOG,Blocks.SPRUCE_WOOD);
        family("birch",WoodType.BIRCH,Blocks.BIRCH_LOG,Blocks.BIRCH_WOOD);
        family("jungle",WoodType.JUNGLE,Blocks.JUNGLE_LOG,Blocks.JUNGLE_WOOD);
        family("acacia",WoodType.ACACIA,Blocks.ACACIA_LOG,Blocks.ACACIA_WOOD);
        family("dark_oak",WoodType.DARK_OAK,Blocks.DARK_OAK_LOG,Blocks.DARK_OAK_WOOD);
        family("mangrove",WoodType.MANGROVE,Blocks.MANGROVE_LOG,Blocks.MANGROVE_WOOD);
        family("cherry",WoodType.CHERRY,Blocks.CHERRY_LOG,Blocks.CHERRY_WOOD);
        family("pale_oak",WoodType.PALE_OAK,Blocks.PALE_OAK_LOG,Blocks.PALE_OAK_WOOD);
        family("poplar",WoodType.POPLAR,Blocks.POPLAR_LOG,Blocks.POPLAR_WOOD);
        family("crimson",WoodType.CRIMSON,Blocks.CRIMSON_STEM,Blocks.CRIMSON_HYPHAE);
        family("warped",WoodType.WARPED,Blocks.WARPED_STEM,Blocks.WARPED_HYPHAE);
        family("bamboo",WoodType.BAMBOO,Blocks.BAMBOO_BLOCK,null);
        family("date_palm",WoodType.JUNGLE,OasisContent.DATE_PALM_LOG,null);
    }

    private static Block registerBlock(String name,Block block) {
        var key=id(name);
        Registry.register(BuiltInRegistries.BLOCK,key,block);
        var item=new BlockItem(block,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,key))
                .useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,key,item);
        item.registerBlocks(Item.BY_BLOCK,item);
        return block;
    }

    private static void family(String family,WoodType wood,Block log,Block bark) {
        String base=family+"_log_";
        boolean fireproof=wood==WoodType.WARPED||wood==WoodType.CRIMSON;
        var parts=List.of(
            new Cut(registerBlock(base+"fence",new FenceBlock(timber(Blocks.OAK_FENCE,base+"fence",log,fireproof))),3),
            new Cut(registerBlock(base+"fence_gate",new FenceGateBlock(wood,timber(Blocks.OAK_FENCE_GATE,base+"fence_gate",log,fireproof))),1),
            new Cut(registerBlock(base+"stairs",new Steps(log,timber(Blocks.OAK_STAIRS,base+"stairs",log,fireproof))),4),
            new Cut(registerBlock(base+"slab",new SlabBlock(timber(Blocks.OAK_SLAB,base+"slab",log,fireproof))),8),
            new Cut(registerBlock(base+"pressure_plate",new Plate(wood,timber(Blocks.OAK_PRESSURE_PLATE,base+"pressure_plate",log,fireproof))),2),
            new Cut(registerBlock(base+"button",new Switch(wood,timber(Blocks.OAK_BUTTON,base+"button",log,fireproof))),4));
        CUTS.put(log.asItem(),parts);
        if(bark!=null)CUTS.put(bark.asItem(),parts);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.BUILDING_BLOCKS)
                .register(tab->parts.forEach(cut->tab.accept(cut.block())));
    }

    private static BlockBehaviour.Properties timber(Block template,String name,Block log,boolean fireproof) {
        if(fireproof) {
            template=switch(template) {
                case FenceBlock b -> Blocks.CRIMSON_FENCE;
                case FenceGateBlock b -> Blocks.CRIMSON_FENCE_GATE;
                case StairBlock b -> Blocks.CRIMSON_STAIRS;
                case SlabBlock b -> Blocks.CRIMSON_SLAB;
                case PressurePlateBlock b -> Blocks.CRIMSON_PRESSURE_PLATE;
                case ButtonBlock b -> Blocks.CRIMSON_BUTTON;
                default -> throw new IllegalArgumentException(name);
            };
        }
        return copy(template,name).mapColor(log.defaultMapColor());
    }
    private static final class Steps extends StairBlock {
        Steps(Block log,Properties props) {super(log.defaultBlockState(),props);}
    }
    private static final class Plate extends PressurePlateBlock {
        Plate(WoodType wood,Properties props) {super(wood.setType(),props);}
    }
    private static final class Switch extends ButtonBlock {
        Switch(WoodType wood,Properties props) {super(wood.setType(),30,props);}
    }

    private static final class Woodcutter extends StonecutterBlock {
        Woodcutter() {super(copy(Blocks.OAK_PLANKS,"woodcutter").strength(2.5F).sound(BlockSoundSets.WOOD));}
        @Override protected InteractionResult useWithoutItem(BlockState state,Level level,BlockPos pos,Player player,BlockHitResult hit) {
            if(!level.isClientSide())player.openMenu(getMenuProvider(state,level,pos));
            return InteractionResult.SUCCESS;
        }
        @Override protected MenuProvider getMenuProvider(BlockState state,Level level,BlockPos pos) {
            return new SimpleMenuProvider((id,inv,p)->new WoodcutterMenu(id,inv,ContainerLevelAccess.create(level,pos)),getName());
        }
    }

    private static final class KilnBlock extends FurnaceBlock {
        KilnBlock() {super(copy(Blocks.FURNACE,"kiln").lightLevel(s->s.getValue(LIT)?13:0));}
        @Override public BlockEntity newBlockEntity(BlockPos pos,BlockState state) {return new Kiln(pos,state);}
        @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level,BlockState state,BlockEntityType<T> type) {
            return createFurnaceTicker(level,type,KILN_TYPE);
        }
        @Override protected void openContainer(Level level,BlockPos pos,Player player) {
            if(level.getBlockEntity(pos) instanceof Kiln kiln)player.openMenu(kiln);
        }
    }
}
