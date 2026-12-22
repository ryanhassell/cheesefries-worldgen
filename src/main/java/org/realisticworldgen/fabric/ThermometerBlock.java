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
import java.util.function.Predicate;

/** Thin wall thermometer: scheduled, loaded-only analog updates and an exact localized action-bar reading. */
public final class ThermometerBlock extends Block {
    /** Direction the readable face points; its supporting wall is on the opposite side. */
    public static final EnumProperty<Direction> FACING=BlockStateProperties.HORIZONTAL_FACING;
    public static final IntegerProperty LEVEL=IntegerProperty.create("level",ThermometerReading.MIN_LEVEL,
            ThermometerReading.MAX_LEVEL);
    // Keep the last sampled signal across chunk unloads. The model still selects only FACING and LEVEL.
    static final IntegerProperty POWER=BlockStateProperties.POWER;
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
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING,Direction.NORTH).setValue(LEVEL,5).setValue(POWER,0));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        builder.add(FACING,LEVEL,POWER);
    }
    @Override protected boolean hasAnalogOutputSignal(BlockState state) {return true;}
    @Override protected int getAnalogOutputSignal(BlockState state,Level level,BlockPos pos,Direction direction) {
        return state.getValue(POWER);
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
            state=indicate(state,reading(server,context.getClickedPos()));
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
        if(!level.isLoaded(pos)||!level.getBlockState(pos).is(this))return;
        refresh(level,pos,reading(level,pos));
        finishTick(level,pos,state);
    }

    // A ticket alone does not imply that a FULL chunk is ready to read.
    static boolean ready(ServerLevel level,BlockPos pos) {
        return level.isLoaded(pos)&&level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4)!=null;
    }

    // A reader in another chunk can return with an old
    // saved output. Retry only across an edge, at the existing 100-tick sample cadence.
    static void finishTick(ServerLevel level,BlockPos pos,BlockState before) {
        Block source=before.getBlock();
        var current=level.getBlockState(pos);
        if(!current.is(source))return;
        level.scheduleTick(pos,source,UPDATE_TICKS);
        int x=pos.getX()&15,z=pos.getZ()&15;
        boolean analog=current.hasAnalogOutputSignal();
        int reach=analog?2:1;
        if(x>=reach&&x<16-reach&&z>=reach&&z<16-reach)return;
        // The cell delegates direct seam notifications here, including the first changed sample.
        boolean notified=analog&&current!=before&&(!(source instanceof ThermometerBlock)||signalChanged(before,current));
        var chunks=level.getChunkSource();
        Predicate<BlockPos> ready=p->ready(level,p);
        for(Direction side:Direction.Plane.HORIZONTAL) {
            var reader=edgeComparator(level,ready,pos,side,analog);
            if(reader==null)continue;
            // Vanilla decides whether a tick is needed, including side inputs and subtract mode.
            if(!notified) {
                if(!level.getBlockTicks().hasScheduledTick(reader,Blocks.COMPARATOR))
                    level.neighborChanged(reader,source,null);
                // A prequeued tick also consumes the new cell value. Preserve it without notifying twice.
                else if(analog||current==before)continue;
            }
            if(level.getBlockTicks().hasScheduledTick(reader,Blocks.COMPARATOR)) {
                // A positive-to-positive output change can leave POWERED unchanged and the
                // comparator chunk clean. Preserve the pending tick or its resulting output.
                var chunk=chunks.getChunkNow(reader.getX()>>4,reader.getZ()>>4);
                if(chunk!=null)chunk.markUnsaved();
            }
        }
    }

    static BlockPos edgeComparator(BlockGetter level,Predicate<BlockPos> ready,BlockPos pos,Direction side) {
        return edgeComparator(level,ready,pos,side,true);
    }

    static BlockPos edgeComparator(BlockGetter level,Predicate<BlockPos> ready,BlockPos pos,Direction side,boolean throughWall) {
        int x=pos.getX()&15,z=pos.getZ()&15;
        int distance=switch(side) {
            case EAST -> 15-x;
            case WEST -> x;
            case SOUTH -> 15-z;
            case NORTH -> z;
            default -> 2;
        };
        if(distance>=(throughWall?2:1))return null;
        BlockPos reader;
        if(throughWall) {
            reader=loadedComparator(level,ready,pos,side);
            if(reader==null||distance==1&&reader.equals(pos.relative(side)))return null;
        } else {
            reader=pos.relative(side);
            if(!ready.test(reader)||!level.getBlockState(reader).is(Blocks.COMPARATOR))return null;
        }
        if(level.getBlockState(reader).getValue(FACING)!=side.getOpposite())return null;
        // A conductor and the comparator can each inspect their side inputs at a corner.
        int across=side.getAxis()==Direction.Axis.X?z:x;
        if(across==0||across==15) {
            Direction lateral=side.getAxis()==Direction.Axis.X?Direction.SOUTH:Direction.EAST;
            if(across==0)lateral=lateral.getOpposite();
            if(!ready.test(reader.relative(lateral))||!ready.test(pos.relative(lateral)))return null;
        }
        return reader;
    }

    static BlockState indicate(BlockState state,ThermometerReading.Reading reading) {
        // A missing observation cannot move the glass or keep a warm signal on.
        if(reading.available())state=state.setValue(LEVEL,reading.level());
        return state.setValue(POWER,reading.signal());
    }

    static boolean signalChanged(BlockState current,BlockState next) {
        return !current.getValue(POWER).equals(next.getValue(POWER));
    }

    private void refresh(ServerLevel level,BlockPos pos,ThermometerReading.Reading reading) {
        BlockState current=level.getBlockState(pos);
        if(!current.is(this))return;
        BlockState next=indicate(current,reading);
        if(next==current||!level.setBlock(pos,next,Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE))return;
        if(signalChanged(current,next))notifyComparators(level,pos,this);
    }

    @Override protected void affectNeighborsAfterRemoval(BlockState state,ServerLevel level,BlockPos pos,boolean moved) {
        // Air has no analog output, so ordinary removal can miss a comparator behind the wall.
        if(state.getValue(POWER)>0&&!level.getBlockState(pos).is(this))notifyComparators(level,pos,this);
    }

    // Clicks can change the reading between scheduled ticks. Persist the vanilla
    // comparator tick here too, before a clean reader chunk can unload.
    static void notifyComparators(ServerLevel level,BlockPos pos,Block source) {
        var chunks=level.getChunkSource();
        Predicate<BlockPos> ready=p->level.isLoaded(p)&&chunks.getChunkNow(p.getX()>>4,p.getZ()>>4)!=null;
        for(Direction side:Direction.Plane.HORIZONTAL) {
            var reader=changedComparator(level,ready,pos,side);
            if(reader==null)continue;
            level.neighborChanged(reader,source,null);
            if(!sameChunk(pos,reader)&&level.getBlockTicks().hasScheduledTick(reader,Blocks.COMPARATOR)) {
                var chunk=chunks.getChunkNow(reader.getX()>>4,reader.getZ()>>4);
                if(chunk!=null)chunk.markUnsaved();
            }
        }
    }

    private static boolean sameChunk(BlockPos a,BlockPos b) {
        return (a.getX()>>4)==(b.getX()>>4)&&(a.getZ()>>4)==(b.getZ()>>4);
    }

    static BlockPos changedComparator(BlockGetter level,Predicate<BlockPos> ready,BlockPos pos,Direction side) {
        if(sameChunk(pos,pos.relative(side,2)))return loadedComparator(level,ready,pos,side);
        // One block in from the edge, a direct reader can still be in our chunk.
        var near=pos.relative(side);
        if(sameChunk(pos,near)&&ready.test(near)&&level.getBlockState(near).is(Blocks.COMPARATOR))return near;
        return edgeComparator(level,ready,pos,side);
    }

    static BlockPos loadedComparator(BlockGetter level,Predicate<BlockPos> loaded,BlockPos pos,Direction side) {
        BlockPos near=pos.relative(side);
        if(!loaded.test(near))return null;
        var state=level.getBlockState(near);
        if(state.is(Blocks.COMPARATOR))return near;
        if(!state.isRedstoneConductor(level,near))return null;
        BlockPos far=near.relative(side);
        return loaded.test(far)&&level.getBlockState(far).is(Blocks.COMPARATOR)?far:null;
    }
    @Override protected InteractionResult useWithoutItem(BlockState state,Level level,BlockPos pos,Player player,
                                                         BlockHitResult hit) {
        if(!(level instanceof ServerLevel server))return InteractionResult.SUCCESS;
        if(!server.isLoaded(pos))return InteractionResult.PASS;
        var observation=observe(server,pos);
        var reading=observation.reading();
        // A click can sample a new band between scheduled ticks. Publish the same observation once.
        refresh(server,pos,reading);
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
            if(!Double.isFinite(celsius))return new Observation(ThermometerReading.unavailable(),null);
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
        double base=level.getBiome(pos).value().getBaseTemperature();
        if(!Double.isFinite(base))return new Observation(ThermometerReading.unavailable(),null);
        double celsius=ThermometerReading.vanillaAirCelsius(base,pos.getY());
        return new Observation(ThermometerReading.of(ThermometerReading.Source.VANILLA,celsius),null);
    }
}
