package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.realisticworldgen.fabric.season.SurfaceAir;

import java.util.Map;
import java.util.WeakHashMap;

/** Thin wall thermometer: scheduled, loaded-only analog updates and an exact localized action-bar reading. */
public final class ThermometerBlock extends Block {
    /** Direction the readable face points; its supporting wall is on the opposite side. */
    public static final EnumProperty<Direction> FACING=BlockStateProperties.HORIZONTAL_FACING;
    public static final IntegerProperty LEVEL=IntegerProperty.create("level",ThermometerReading.MIN_LEVEL,
            ThermometerReading.MAX_LEVEL);
    public static final int UPDATE_TICKS=100;
    private static final Map<ServerLevel,ThermometerSpells> SPELLS=new WeakHashMap<>();
    private record Observation(ThermometerReading.Reading reading,ThermometerSpells.Notice notice) {}
    public static final String READING_KEY="block.realistic_worldgen.thermometer.reading";
    public static final String ESTIMATE_KEY="block.realistic_worldgen.thermometer.estimate";
    public static final String UNAVAILABLE_KEY="block.realistic_worldgen.thermometer.unavailable";
    private static final Map<Direction,VoxelShape> SHAPES=Map.of(
            Direction.NORTH,Block.box(4,0,15,12,16,16),
            Direction.SOUTH,Block.box(4,0,0,12,16,1),
            Direction.WEST,Block.box(15,0,4,16,16,12),
            Direction.EAST,Block.box(0,0,4,1,16,12));

    public ThermometerBlock(Properties properties) {
        super(properties);registerDefaultState(stateDefinition.any().setValue(FACING,Direction.NORTH).setValue(LEVEL,5));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        builder.add(FACING,LEVEL);
    }
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return SHAPES.get(state.getValue(FACING));
    }
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        Direction facing=state.getValue(FACING);BlockPos support=supportPosition(pos,facing);
        return level.getBlockState(support).isFaceSturdy(level,support,facing);
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction facing=context.getClickedFace();if(!facing.getAxis().isHorizontal())return null;
        var state=defaultBlockState().setValue(FACING,facing);
        if(context.getLevel() instanceof ServerLevel server) {
            var reading=reading(server,context.getClickedPos());if(reading.available())state=state.setValue(LEVEL,reading.level());
        }
        return state.canSurvive(context.getLevel(),context.getClickedPos())?state:null;
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,
                                               Direction direction,BlockPos neighborPos,BlockState neighbor,RandomSource random) {
        return direction==state.getValue(FACING).getOpposite()&&!state.canSurvive(level,pos)
                ?Blocks.AIR.defaultBlockState():super.updateShape(state,level,ticks,pos,direction,neighborPos,neighbor,random);
    }
    @Override protected void onPlace(BlockState state,Level level,BlockPos pos,BlockState oldState,boolean moved) {
        if(level instanceof ServerLevel server&&!oldState.is(this))server.scheduleTick(pos,this,initialDelay(pos));
    }
    @Override protected void tick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        var reading=reading(level,pos);BlockState current=level.getBlockState(pos);
        if(!current.is(this))return;
        if(reading.available()&&current.getValue(LEVEL)!=reading.level())
            level.setBlock(pos,current.setValue(LEVEL,reading.level()),Block.UPDATE_CLIENTS);
        if(level.getBlockState(pos).is(this))level.scheduleTick(pos,this,UPDATE_TICKS);
    }
    @Override protected InteractionResult useWithoutItem(BlockState state,Level level,BlockPos pos,Player player,
                                                         BlockHitResult hit) {
        if(!(level instanceof ServerLevel server))return InteractionResult.SUCCESS;
        var observation=observe(server,pos);
        var reading=observation.reading();
        var notice=observation.notice();
        String key=reading.source()==ThermometerReading.Source.VANILLA?ESTIMATE_KEY:READING_KEY;
        player.sendOverlayMessage(notice!=null?notice.message(reading)
                :reading.available()?Component.translatable(key,reading.formattedCelsius())
                :Component.translatable(UNAVAILABLE_KEY));
        return InteractionResult.SUCCESS_SERVER;
    }
    @Override protected BlockState rotate(BlockState state,Rotation rotation) {
        return state.setValue(FACING,rotation.rotate(state.getValue(FACING)));
    }
    @Override protected BlockState mirror(BlockState state,Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(FACING)));
    }

    static BlockPos supportPosition(BlockPos pos,Direction facing) {
        if(pos==null||facing==null||!facing.getAxis().isHorizontal())
            throw new IllegalArgumentException("horizontal thermometer support required");
        return pos.relative(facing.getOpposite());
    }
    static int initialDelay(BlockPos pos) {
        if(pos==null)throw new IllegalArgumentException("thermometer position required");
        long value=pos.asLong()^0x9e3779b97f4a7c15L;value^=value>>>33;value*=0xff51afd7ed558ccdL;value^=value>>>33;
        return 1+(int)Math.floorMod(value,UPDATE_TICKS);
    }

    static ThermometerReading.Reading reading(ServerLevel level,BlockPos pos) {
        return observe(level,pos).reading();
    }

    private static Observation observe(ServerLevel level,BlockPos pos) {
        if(level==null||pos==null)throw new IllegalArgumentException("thermometer world position required");
        if(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator) {
            var model=generator.model();var clock=WeatherClockService.observe(level);
            double celsius=SurfaceAir.celsius(level,pos,model,clock);
            int cell=model.grid.cellAt(pos.getX()+.5,pos.getZ()+.5);
            var snapshot=AtmosphereService.snapshot(level);
            long tick=clock.targetWeatherTick();
            boolean live=clock.pendingTicks()==0 && ThermometerSpells.live(snapshot,tick);
            // Same cached anomaly as the dial, already relative to local climatology.
            double anomaly=live?SurfaceAir.frame(level,model,cell,clock).anomalyC():0;
            var spells=SPELLS.computeIfAbsent(level,ignored->new ThermometerSpells());
            var notice=spells.observe(cell,live?snapshot.frameB().sourceId():0,tick,level.getGameTime(),anomaly,celsius);
            return new Observation(ThermometerReading.of(ThermometerReading.Source.PLANET,celsius),notice);
        }
        double celsius=ThermometerReading.vanillaAirCelsius(level.getBiome(pos).value().getBaseTemperature(),pos.getY());
        return new Observation(ThermometerReading.of(ThermometerReading.Source.VANILLA,celsius),null);
    }
}
