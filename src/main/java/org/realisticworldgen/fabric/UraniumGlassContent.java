package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.TransparentBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.material.MapColor;
import org.realisticworldgen.planet.Radiation;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;

/** MU-GLASS (M2-3), MATERIAL-USES-2 section 2, option C: {@code uranium_glass} and {@code uranium_glass_pane}. Light 0 in both states; the
 *  {@code fluorescing} state renders full-bright ({@code emissiveRendering}) and lights nothing. {@link UraniumGlassRules} holds the three triggers;
 *  this class reads the world for them every {@link #UPDATE_TICKS} ticks on a scheduled tick (the thermometer's pattern), placed blocks only, six
 *  neighbours at most and no flood search. */
public final class UraniumGlassContent {
    private UraniumGlassContent() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    /** Declared before the blocks: their constructors read it. */
    public static final BooleanProperty FLUORESCING=BooleanProperty.create("fluorescing");
    public static final int UPDATE_TICKS=100;
    public static final Identifier GLASS_ID=id("uranium_glass"),PANE_ID=id("uranium_glass_pane");
    /** The blocks that excite touching glass (trigger 3). Pitchblende only; NO-14 lays the block. Autunite and torbernite are not in it. */
    public static final TagKey<Block> PITCHBLENDE=TagKey.create(Registries.BLOCK,id("pitchblende"));

    private static BlockBehaviour.Properties properties(Identifier id) {
        // no lightLevel: the default is 0, in every state
        return BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id)).mapColor(MapColor.COLOR_LIGHT_GREEN).strength(.3F)
                .sound(BlockSoundSets.GLASS).noOcclusion().isValidSpawn((s,l,p,t)->false).isRedstoneConductor((s,l,p)->false)
                .isSuffocating((s,l,p)->false).isViewBlocking((s,l,p,a)->false).emissiveRendering(s->s.getValue(FLUORESCING));
    }

    /** The full block. */
    public static final class GlassBlock extends TransparentBlock {
        GlassBlock(Properties p) {super(p);registerDefaultState(stateDefinition.any().setValue(FLUORESCING,false));}
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> b) {b.add(FLUORESCING);}
        @Override protected void onPlace(BlockState state,Level level,BlockPos pos,BlockState old,boolean moved) {schedule(level,pos,this,old);}
        @Override protected void tick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {update(level,pos,this);}
    }

    /** The pane: vanilla's glass pane behaviour (connections, water) with the same state. */
    public static final class PaneBlock extends IronBarsBlock {
        PaneBlock(Properties p) {super(p);registerDefaultState(defaultBlockState().setValue(FLUORESCING,false));}
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> b) {
            super.createBlockStateDefinition(b);b.add(FLUORESCING);
        }
        @Override protected void onPlace(BlockState state,Level level,BlockPos pos,BlockState old,boolean moved) {schedule(level,pos,this,old);}
        @Override protected void tick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {update(level,pos,this);}
    }

    public static final GlassBlock GLASS=new GlassBlock(properties(GLASS_ID));
    public static final PaneBlock PANE=new PaneBlock(properties(PANE_ID));
    public static final BlockItem GLASS_ITEM=new BlockItem(GLASS,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,GLASS_ID)).useBlockDescriptionPrefix());
    public static final BlockItem PANE_ITEM=new BlockItem(PANE,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,PANE_ID)).useBlockDescriptionPrefix());

    // ---------------------------------------------------------------- the scheduled check

    /** The tick offset that spreads a wall of panes over the whole interval: 1 to {@link #UPDATE_TICKS}, from the position. */
    static int initialDelay(BlockPos pos) {
        long v=pos.asLong()^0x9e3779b97f4a7c15L;v^=v>>>33;v*=0xff51afd7ed558ccdL;v^=v>>>33;
        return 1+(int)Math.floorMod(v,(long)UPDATE_TICKS);
    }

    static void schedule(Level level,BlockPos pos,Block block,BlockState old) {
        if(level instanceof ServerLevel server&&!old.is(block)) server.scheduleTick(pos,block,initialDelay(pos));
    }

    /** One check: set the state if it changed, then schedule the next. */
    static void update(ServerLevel level,BlockPos pos,Block block) {
        BlockState now=level.getBlockState(pos);
        if(!now.is(block)) return;
        boolean on=excited(level,pos);
        if(now.getValue(FLUORESCING)!=on) level.setBlock(pos,now.setValue(FLUORESCING,on),Block.UPDATE_CLIENTS);
        level.scheduleTick(pos,block,UPDATE_TICKS);
    }

    /** Whether any of the three triggers holds at the block ({@link UraniumGlassRules#excited}, with the readings taken lazily). */
    static boolean excited(ServerLevel level,BlockPos pos) {
        var radiation=level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator g?Radiation.of(g.model()):null;
        double x=pos.getX()+.5,y=pos.getY()+.5,z=pos.getZ()+.5;
        return UraniumGlassRules.excited(level.getBrightness(LightLayer.SKY,pos),level.isBrightOutside(),()->sunOcclusion(level,pos),
                ()->radiation==null?0:radiation.radonAt(x,y,z),touchesPitchblende(level,pos),()->radiation==null?0:radiation.fieldAt(x,y,z));
    }

    /** The six neighbours, never a search. */
    static boolean touchesPitchblende(Level level,BlockPos pos) {
        for(Direction d:Direction.values()) if(level.getBlockState(pos.relative(d)).is(PITCHBLENDE)) return true;
        return false;
    }

    /** The sun occlusion at a block: the planet's weather sample when it has frames, else the vanilla rain level. */
    static float sunOcclusion(ServerLevel level,BlockPos pos) {
        try {
            var snap=AtmosphereService.snapshot(level);
            if(snap!=null&&snap.frameA()!=null&&snap.frameB()!=null&&level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator g)
                return WeatherSampler.sample(snap.frameA(),snap.frameB(),pos.getX()+.5,pos.getY()+.5,pos.getZ()+.5,Double.NaN,
                        snap.targetWeatherTick(),WeatherSampler.surfaceOf(g.model()),null).sunOcclusion;
        } catch(RuntimeException e) {
            // fall through to the vanilla rain level
        }
        return level.getRainLevel(1F);
    }

    private static boolean registered;
    /** Called from WorldgenContent.register next to RadiationContent, so the in-memory tests register the same way the game does. */
    static synchronized void register() {
        if(registered) return;
        registered=true;
        Registry.register(BuiltInRegistries.BLOCK,GLASS_ID,GLASS);
        Registry.register(BuiltInRegistries.BLOCK,PANE_ID,PANE);
        Registry.register(BuiltInRegistries.ITEM,GLASS_ID,GLASS_ITEM);
        Registry.register(BuiltInRegistries.ITEM,PANE_ID,PANE_ITEM);
        GLASS_ITEM.registerBlocks(Item.BY_BLOCK,GLASS_ITEM);
        PANE_ITEM.registerBlocks(Item.BY_BLOCK,PANE_ITEM);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.COLORED_BLOCKS).register(e->{e.accept(GLASS_ITEM);e.accept(PANE_ITEM);});
    }
}
