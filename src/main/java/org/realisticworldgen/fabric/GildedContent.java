package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityType;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.sounds.BlockSoundSet;
import net.minecraft.world.level.block.entity.BlockEntityTypes;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.level.storage.loot.LootTable;
import org.jspecify.annotations.Nullable;
import org.realisticworldgen.planet.PlacerHost;
import org.realisticworldgen.planet.RockFamily;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** The gilded river sediments (RIVER-GOLD 3.2, 3.4): seven brushable blocks, one per host, each turning into its plain host when
 *  brushed. Registered after {@link WorldgenContent} (black sand is its block). The host list is the one in
 *  {@code art/_tools/gilded_picks.json}; {@code GildedContentTests} keeps the two in step. */
public final class GildedContent {
    private GildedContent() {}

    public static final GildedBlock SAND=block("sand",Blocks.SAND,MapColor.SAND,NoteBlockInstrument.SNARE,.25F,BlockSoundSets.SUSPICIOUS_SAND,
            false,false,PlacerLoot.LEAN);
    public static final GildedBlock RED_SAND=block("red_sand",Blocks.RED_SAND,MapColor.COLOR_ORANGE,NoteBlockInstrument.SNARE,.25F,
            BlockSoundSets.SUSPICIOUS_SAND,false,false,PlacerLoot.LEAN);
    public static final GildedBlock GRAVEL=block("gravel",Blocks.GRAVEL,MapColor.STONE,NoteBlockInstrument.SNARE,.25F,
            BlockSoundSets.SUSPICIOUS_GRAVEL,true,false,PlacerLoot.PAYSTREAK);
    /** PF-D1b. Gravel on the LEAN table, for the marmot's spoil fan (marmot.md Decided): the same frozen tiles as {@link #GRAVEL} (no new art), so a
     *  fan is never a paystreak. NOT in {@link #ALL} or {@link #HOSTS} (the seven picked hosts stay seven) and no host maps to it: only the marmot's fan lays it. */
    public static final GildedBlock GRAVEL_LEAN=block("gravel_lean",Blocks.GRAVEL,MapColor.STONE,NoteBlockInstrument.SNARE,.25F,
            BlockSoundSets.SUSPICIOUS_GRAVEL,true,false,PlacerLoot.LEAN);
    public static final GildedBlock MUD=block("mud",Blocks.MUD,MapColor.TERRACOTTA_CYAN,null,.35F,BlockSoundSets.MUD,false,true,PlacerLoot.LEAN);
    /** Vanilla clay's sound (gravel's), read from the block rather than assumed. */
    public static final GildedBlock CLAY=block("clay",Blocks.CLAY,MapColor.CLAY,NoteBlockInstrument.FLUTE,.35F,
            Blocks.CLAY.defaultBlockState().getSounds().orElseThrow(),false,true,PlacerLoot.LEAN);
    /** Cobblestone parity: hard, needs a pickaxe to drop, gravel-sounding brush, never falls. */
    public static final GildedBlock COBBLESTONE=new GildedBlock.River(Blocks.COBBLESTONE,SoundEvents.BRUSH_GRAVEL,SoundEvents.BRUSH_GRAVEL_COMPLETED,
            true,PlacerLoot.PAYSTREAK,BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("gilded_cobblestone")))
                    .mapColor(MapColor.STONE).instrument(NoteBlockInstrument.BASEDRUM).sound(BlockSoundSets.STONE).strength(1.0F)
                    .requiresCorrectToolForDrops().pushReaction(PushReaction.POPPED));
    public static final GildedBlock BLACK_SAND=block("black_sand",WorldgenContent.BLACK_SAND,MapColor.COLOR_BLACK,NoteBlockInstrument.SNARE,.25F,
            BlockSoundSets.SUSPICIOUS_SAND,false,false,PlacerLoot.BLACK_SAND);

    /** Every gilded block, in creative-tab order. */
    public static final List<GildedBlock> ALL=List.of(SAND,RED_SAND,GRAVEL,MUD,CLAY,COBBLESTONE,BLACK_SAND);

    /** The host names, in the order of {@link #ALL}; the same seven as {@code art/_tools/gilded_picks.json}. */
    public static final List<String> HOSTS=List.of("sand","red_sand","gravel","mud","clay","cobblestone","black_sand");

    private static final Map<Block,GildedBlock> BY_HOST=new IdentityHashMap<>();

    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    private static GildedBlock block(String host,Block hostBlock,MapColor color,@Nullable NoteBlockInstrument instrument,float strength,
            ResourceKey<BlockSoundSet> sound,boolean gravelBrush,boolean settled,ResourceKey<LootTable> table) {
        var properties=BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("gilded_"+host)))
                .mapColor(color).sound(sound).strength(strength).pushReaction(PushReaction.POPPED);
        if(instrument!=null) properties.instrument(instrument);
        var brush=gravelBrush?SoundEvents.BRUSH_GRAVEL:SoundEvents.BRUSH_SAND;
        var done=gravelBrush?SoundEvents.BRUSH_GRAVEL_COMPLETED:SoundEvents.BRUSH_SAND_COMPLETED;
        if(host.equals("gravel_lean")) return new GildedBlock(hostBlock,brush,done,settled,table,properties);
        return new GildedBlock.River(hostBlock,brush,done,settled,table,properties);
    }

    /** The gilded block for a bed block, or null when the host has none (the bed stays plain). Every family gravel maps to the
     *  one gilded gravel until a lithology-coloured set replaces those entries. Filled by {@link #register()}. */
    public static @Nullable Block forHost(Block host) {
        return BY_HOST.get(host);
    }

    /** How the placer rule sees a gilded block's host: loose sand, coarse gravel and cobble, slack-water fines, black sand. */
    public static PlacerHost hostClass(Block gilded) {
        if(gilded==SAND||gilded==RED_SAND) return PlacerHost.SAND;
        if(gilded==GRAVEL||gilded==COBBLESTONE) return PlacerHost.COARSE;
        if(gilded==MUD||gilded==CLAY) return PlacerHost.FINE;
        if(gilded==BLACK_SAND) return PlacerHost.BLACK_SAND;
        throw new IllegalArgumentException("not a gilded block: "+gilded);
    }

    /** The registry path of a gilded block ({@code gilded_sand}, ...). */
    public static String name(Block gilded) {
        return BuiltInRegistries.BLOCK.getKey(gilded).getPath();
    }

    public static void register() {
        var items=new ArrayList<BlockItem>();
        for(int i=0;i<ALL.size();i++) {
            var block=ALL.get(i);
            var id=id("gilded_"+HOSTS.get(i));
            Registry.register(BuiltInRegistries.BLOCK,id,block);
            var item=new BlockItem(block,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id)).useBlockDescriptionPrefix());
            Registry.register(BuiltInRegistries.ITEM,id,item);
            item.registerBlocks(Item.BY_BLOCK,item);
            items.add(item);
            // Fabric implements addValidBlock through a mixin on BlockEntityType; the offline test JVM has no loader (see
            // WorldgenContent.SUSPICIOUS_PEAT), and GildedTestSupport puts these blocks into the type's set by reflection instead.
            try {((FabricBlockEntityType)BlockEntityTypes.BRUSHABLE_BLOCK).addValidBlock(block);}
            catch(AssertionError|LinkageError offline) {/* no mixins outside the game */}
        }
        var leanId=id("gilded_gravel_lean");
        Registry.register(BuiltInRegistries.BLOCK,leanId,GRAVEL_LEAN);
        var leanItem=new BlockItem(GRAVEL_LEAN,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,leanId)).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,leanId,leanItem);
        leanItem.registerBlocks(Item.BY_BLOCK,leanItem);
        items.add(leanItem);
        try {((FabricBlockEntityType)BlockEntityTypes.BRUSHABLE_BLOCK).addValidBlock(GRAVEL_LEAN);}
        catch(AssertionError|LinkageError offline) {/* no mixins outside the game */}
        BY_HOST.put(Blocks.SAND,SAND);BY_HOST.put(Blocks.RED_SAND,RED_SAND);BY_HOST.put(Blocks.GRAVEL,GRAVEL);BY_HOST.put(Blocks.MUD,MUD);
        BY_HOST.put(Blocks.CLAY,CLAY);BY_HOST.put(Blocks.COBBLESTONE,COBBLESTONE);BY_HOST.put(WorldgenContent.BLACK_SAND,BLACK_SAND);
        for(var family:RockFamily.values()) {
            var gravel=RockContent.gravel(family);
            if(gravel!=null) BY_HOST.put(gravel,GRAVEL);
        }
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->items.forEach(entries::accept));
    }
}
