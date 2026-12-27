package org.realisticworldgen.fabric;

import java.util.Collections;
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
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
import net.minecraft.world.level.material.MapColor;

/** Natural faces yield loose specimens. Only building stones can be placed. */
public final class AdditionalMinerals {
    private AdditionalMinerals() {}

    // Keep the catalogue usable before Minecraft's block and item registries are ready.
    private static final Map<String,String> HOSTS;
    static {
        var hosts=new LinkedHashMap<String,String>();
        hosts.put("cobaltite","mica_schist");
        hosts.put("graphite","mica_schist");
        hosts.put("kyanite","mica_schist");
        hosts.put("barite","dolostone");
        hosts.put("celestine","dolostone");
        hosts.put("rhodochrosite","dolostone");
        hosts.put("pyrolusite","dolostone");
        hosts.put("magnesite","dunite");
        hosts.put("zircon","sandstone");
        hosts.put("monazite","sandstone");
        hosts.put("molybdenite","granite");
        hosts.put("bismuthinite","granite");
        hosts.put("topaz","rhyolite");
        hosts.put("spodumene","granitic_pegmatite");
        hosts.put("columbite","granitic_pegmatite");
        hosts.put("tourmaline","granitic_pegmatite");
        HOSTS=Collections.unmodifiableMap(hosts);
    }

    public static Set<String> ids() {return HOSTS.keySet();}
    public static String host(String mineralPath) {return HOSTS.get(mineralPath);}
    /** Only the five new host rocks. Granite and sandstone keep their vanilla blocks. */
    public static Block rock(String hostPath) {return Content.rocks.get(hostPath);}
    public static Block ore(String mineralPath) {return Content.ores.get(mineralPath);}
    public static Item sample(String mineralPath) {return Content.samples.get(mineralPath);}

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);
    }

    private static Item.Properties item(String path) {
        return new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id(path)));
    }

    private static BlockBehaviour.Properties stone(String path,MapColor color) {
        return BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id(path)))
                .mapColor(color).sound(BlockSoundSets.STONE).instrument(NoteBlockInstrument.BASEDRUM)
                .requiresCorrectToolForDrops();
    }

    private static String faceId(String mineral) {
        return host(mineral)+"_"+mineral+"_ore";
    }

    private static Block face(String mineral,Block host,Item sample) {
        var color=host.defaultBlockState().getMapColor(EmptyBlockGetter.INSTANCE,BlockPos.ZERO);
        return new Block(stone(faceId(mineral),color).strength(3,3)) {
            @Override protected ItemStack getCloneItemStack(LevelReader level,BlockPos pos,BlockState state,boolean data) {
                return new ItemStack(sample);
            }
        };
    }

    private static final class Content {
        static final Map<String,Block> rocks=new LinkedHashMap<>();
        static final Map<String,Block> ores=new LinkedHashMap<>();
        static final Map<String,Item> samples=new LinkedHashMap<>();

        private static void add(String path,MapColor color,float hardness) {
            rocks.put(path,new Block(stone(path,color).strength(hardness,6)));
        }

        static {
            add("mica_schist",MapColor.STONE,1.5F);
            add("dolostone",MapColor.TERRACOTTA_WHITE,1.5F);
            add("dunite",MapColor.TERRACOTTA_GREEN,1.8F);
            add("rhyolite",MapColor.TERRACOTTA_PINK,1.5F);
            add("granitic_pegmatite",MapColor.QUARTZ,1.8F);
            HOSTS.forEach((mineral,path)->{
                var host=switch(path) {
                    case "sandstone" -> Blocks.SANDSTONE;
                    case "granite" -> Blocks.GRANITE;
                    default -> rocks.get(path);
                };
                var sample=new Item(FieldMineralTrims.sample(item(mineral),mineral));
                samples.put(mineral,sample);
                ores.put(mineral,face(mineral,host,sample));
            });
        }
    }

    private static boolean registered;
    public static synchronized void register() {
        if(registered) return;
        Content.rocks.forEach((path,block)->{
            Registry.register(BuiltInRegistries.BLOCK,id(path),block);
            var form=new BlockItem(block,item(path).useBlockDescriptionPrefix());
            Registry.register(BuiltInRegistries.ITEM,id(path),form);
            form.registerBlocks(Item.BY_BLOCK,form);
        });
        for(String mineral:ids()) {
            Registry.register(BuiltInRegistries.BLOCK,id(faceId(mineral)),ore(mineral));
            Registry.register(BuiltInRegistries.ITEM,id(mineral),sample(mineral));
        }
        for(var tab:List.of(CreativeModeTabs.NATURAL_BLOCKS,CreativeModeTabs.BUILDING_BLOCKS)) {
            CreativeModeTabEvents.modifyOutputEvent(tab).register(entries->{
                for(var rock:Content.rocks.values()) entries.accept(rock);
            });
        }
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.INGREDIENTS).register(entries->{
            for(var sample:Content.samples.values()) entries.accept(sample);
        });
        registered=true;
    }
}
