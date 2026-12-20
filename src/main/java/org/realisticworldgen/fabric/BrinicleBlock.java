package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.InsideBlockEffectApplier;
import net.minecraft.world.entity.InsideBlockEffectType;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Locale;

/** R483. A brinicle: the "icicle of death" that grows down from sea ice. As sea ice freezes it squeezes its salt out as
 *  a brine far colder and heavier than the sea, which drains out of the ice's underside in a thread and sinks; the
 *  seawater it falls through freezes round it into a tube of ice, and the tube grows down with the brine inside it. If
 *  the sea is shallow enough it reaches the floor, and there the brine runs out across the bottom and freezes a web of ice
 *  over it, killing the urchins and starfish in its path.
 *
 *  Nothing vanilla is honest for it: an icicle hangs in air from a thaw, and ice is a sheet. So it is its own block, a
 *  hanging column in {@link Part}s drawn as vanilla draws a speleothem -- a cross of sprites -- always standing in the sea
 *  it grew in (waterlogged, so it never makes a hole in the water), and its web on the floor is vanilla's own ice, laid
 *  into the top of the sea bed, which is what frozen sea over sediment is (R225).
 *
 *  <b>It grows</b>, slowly and on scheduled ticks only: its {@link Part#TIP} adds a segment under itself every few
 *  minutes into the sea's own still water, as long as the column stays under {@link #LONGEST}; where the next block down
 *  is the bed, the tip becomes the {@link Part#FOOT} and from then on the foot freezes one more strand of web every few
 *  minutes, {@link #SPREAD} counting them, until {@link #WEB_MOST}. It never changes any water but the block it grows
 *  into, which keeps its water as the brinicle's own, and the web is laid into the bed, never into the sea.
 *
 *  It hangs from sea ice ({@link Part#ROOT}) and from the segment over it: break the ice and the whole column comes away
 *  (leaving its water); break a segment and what is under it goes, while what is over it becomes a new tip and grows again.
 *  Anything that touches it takes the freezing powder snow gives. Ice, so only silk touch keeps it. */
public final class BrinicleBlock extends Block implements SimpleWaterloggedBlock {
    public enum Part implements StringRepresentable {
        /** Frozen onto the underside of the sea ice. */
        ROOT,
        /** The tube between. */
        SHAFT,
        /** The growing end, the brine still running out of it. */
        TIP,
        /** Where it has reached the floor, flaring out over the web. */
        FOOT;
        @Override public String getSerializedName() {return name().toLowerCase(Locale.ROOT);}
    }
    public static final EnumProperty<Part> PART=EnumProperty.create("part",Part.class);
    public static final BooleanProperty WATERLOGGED=BlockStateProperties.WATERLOGGED;
    public static final IntegerProperty SPREAD=IntegerProperty.create("spread",0,15);
    /** The longest column, in blocks from the ice, that the brine stays cold and heavy enough to keep growing. */
    public static final int LONGEST=16;
    /** Web blocks a foot freezes over its life, generation and play together. */
    public static final int WEB_MOST=15;
    /** How far from the foot, in blocks either way, a strand of web can run. */
    public static final int WEB_REACH=5;
    /** Ticks between one growth step and the next: two and a half to five minutes. */
    public static final int GROW_DELAY=3000,GROW_JITTER=3000;

    private static final VoxelShape ROOT_SHAPE=Block.column(8.0,0.0,16.0),SHAFT_SHAPE=Block.column(6.0,0.0,16.0),
            TIP_SHAPE=Block.column(4.0,4.0,16.0),FOOT_SHAPE=Block.column(10.0,0.0,16.0),
            /** Contact: a texel or two round the tube, so an animal that brushes it is touched. */
            CONTACT=Block.column(10.0,0.0,16.0);

    public BrinicleBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(PART,Part.TIP).setValue(WATERLOGGED,Boolean.TRUE).setValue(SPREAD,0));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(PART,WATERLOGGED,SPREAD);}
    public BlockState part(Part part) {return defaultBlockState().setValue(PART,part);}

    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return switch(state.getValue(PART)) {case ROOT->ROOT_SHAPE;case SHAFT->SHAFT_SHAPE;case TIP->TIP_SHAPE;case FOOT->FOOT_SHAPE;};
    }
    @Override protected VoxelShape getEntityInsideCollisionShape(BlockState state,BlockGetter level,BlockPos pos,Entity entity) {return CONTACT;}
    /** R483: what touches it freezes, as powder snow freezes what stands in it. */
    @Override protected void entityInside(BlockState state,Level level,BlockPos pos,Entity entity,InsideBlockEffectApplier effects,boolean pastEdges) {
        effects.apply(InsideBlockEffectType.FREEZE);
    }

    /** Sea ice to hang from. */
    static boolean ice(BlockState state,LevelReader level,BlockPos pos) {
        return state.is(BlockTags.ICE)&&state.isFaceSturdy(level,pos,Direction.DOWN);
    }
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        var above=level.getBlockState(pos.above());
        if(state.getValue(PART)==Part.ROOT) return ice(above,level,pos.above());
        return above.is(this)&&(above.getValue(PART)==Part.ROOT||above.getValue(PART)==Part.SHAFT);
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighbourPos,BlockState neighbour,RandomSource random) {
        if(state.getValue(WATERLOGGED)) ticks.scheduleTick(pos,Fluids.WATER,Fluids.WATER.getTickDelay(level));
        // Its hold gone: the level destroys it, leaving its water, and the segment under it in turn.
        if(direction==Direction.UP&&!state.canSurvive(level,pos)) return Blocks.AIR.defaultBlockState();
        // The column cut under it: this is the end now, and grows on from here.
        var part=state.getValue(PART);
        if(direction==Direction.DOWN&&(part==Part.ROOT||part==Part.SHAFT)&&!neighbour.is(this)) {
            ticks.scheduleTick(pos,this,delay(random));
            return part==Part.ROOT?state:state.setValue(PART,Part.TIP);
        }
        return state;
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        var level=context.getLevel();var pos=context.getClickedPos();
        var above=level.getBlockState(pos.above());
        var part=above.is(this)?Part.TIP:Part.ROOT;
        var state=part(part).setValue(WATERLOGGED,level.getFluidState(pos).isSourceOfType(Fluids.WATER));
        return state.canSurvive(level,pos)?state:null;
    }
    @Override protected void onPlace(BlockState state,Level level,BlockPos pos,BlockState old,boolean moved) {
        if(!level.isClientSide()&&state.getValue(WATERLOGGED)&&!old.is(this)) level.scheduleTick(pos,this,delay(level.getRandom()));
    }
    @Override protected FluidState getFluidState(BlockState state) {
        return state.getValue(WATERLOGGED)?Fluids.WATER.getSource():super.getFluidState(state);
    }

    public static int delay(RandomSource random) {return GROW_DELAY+random.nextInt(GROW_JITTER);}

    /** One growth step, on the tick the block scheduled for itself. A new tip schedules its own next step as it is
     *  placed ({@link #onPlace}); a tip that has become the foot, and a foot with web still to freeze, are due again here. */
    @Override protected void tick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        boolean more=step(new World() {
            @Override public BlockState get(BlockPos at) {return level.isLoaded(at)?level.getBlockState(at):Blocks.BEDROCK.defaultBlockState();}
            @Override public void set(BlockPos at,BlockState to) {level.setBlock(at,to,Block.UPDATE_ALL);}
        },pos,random);
        var now=level.getBlockState(pos);
        if(more&&now.is(this)&&now.getValue(PART)==Part.FOOT) level.scheduleTick(pos,this,delay(random));
    }

    /** What a growth step reads and writes: the level, or a test's blocks. */
    public interface World {BlockState get(BlockPos at);void set(BlockPos at,BlockState state);}

    /** A growth step at {@code pos}: a tip grows a segment down into still sea water, or becomes the foot where the bed is
     *  under it; a foot freezes one more strand of web. True when there is more to grow (the next tick is due at the new
     *  tip if one was laid, else here). */
    public static boolean step(World world,BlockPos pos,RandomSource random) {
        var state=world.get(pos);
        if(!state.is(DryColdContent.BRINICLE)||!state.getValue(WATERLOGGED)) return false;
        var part=state.getValue(PART);
        var below=pos.below();var under=world.get(below);
        if(part==Part.TIP||part==Part.ROOT&&!under.is(DryColdContent.BRINICLE)) {
            if(under.is(Blocks.WATER)&&under.getFluidState().isSource()) {
                if(length(world,pos)>=LONGEST) return false;
                if(part==Part.TIP) world.set(pos,state.setValue(PART,Part.SHAFT));
                world.set(below,DryColdContent.BRINICLE.part(Part.TIP));
                return true;
            }
            if(!bed(under)||part==Part.ROOT) return false;
            world.set(pos,state.setValue(PART,Part.FOOT).setValue(SPREAD,0));
            freeze(world,below);
            return true;
        }
        if(part==Part.FOOT) {
            int spread=state.getValue(SPREAD);
            if(spread>=WEB_MOST) return false;
            if(web(world,pos,random)) world.set(pos,state.setValue(SPREAD,spread+1));
            return spread+1<WEB_MOST;
        }
        return false;
    }
    /** Blocks from the ice down to and including {@code pos}, at most {@link #LONGEST}+1 read. */
    static int length(World world,BlockPos pos) {
        int n=0;var at=pos.mutable();
        while(n<=LONGEST&&world.get(at).is(DryColdContent.BRINICLE)) {n++;at.move(Direction.UP);}
        return n;
    }
    /** Sea bed the brine can freeze into: the loose and soft floors and the stone under them. */
    public static boolean bed(BlockState state) {
        if(!DryColdDecoration.mayAlterGround(state)) return false;
        return state.is(BlockTags.SAND)||state.is(BlockTags.DIRT)||state.is(Blocks.GRAVEL)||state.is(Blocks.CLAY)||state.is(Blocks.MUD)
                ||state.is(BlockTags.BASE_STONE_OVERWORLD)||state.is(WorldgenContent.GREY_MUD);
    }
    static void freeze(World world,BlockPos at) {world.set(at,Blocks.ICE.defaultBlockState());}

    /** One more strand of the web round the foot at {@code foot}: a walk from the foot out along the web already frozen,
     *  a step in a random direction at a time, that freezes the first unfrozen bed it steps onto -- but only where that
     *  bed touches the web on one side alone, so the web grows out in threads and branches and never fills into a disc
     *  or a ring. The floor a strand follows may step a block up or down. False when six walks found nowhere to go. */
    public static boolean web(World world,BlockPos foot,RandomSource random) {
        for(int attempt=0;attempt<6;attempt++) {
            int x=foot.getX(),z=foot.getZ(),y=foot.getY()-1;
            for(int step=0;step<4*WEB_REACH;step++) {
                var d=Direction.Plane.HORIZONTAL.getRandomDirection(random);
                int nx=x+d.getStepX(),nz=z+d.getStepZ();
                if(Math.abs(nx-foot.getX())>WEB_REACH||Math.abs(nz-foot.getZ())>WEB_REACH) break;
                int ny=floor(world,nx,y,nz);
                if(ny==Integer.MIN_VALUE) break;
                var at=new BlockPos(nx,ny,nz);var floor=world.get(at);
                if(floor.is(Blocks.ICE)) {x=nx;z=nz;y=ny;continue;}
                if(!bed(floor)||icyNeighbours(world,nx,ny,nz)>1) break;
                freeze(world,at);
                return true;
            }
        }
        return false;
    }
    /** The top of the sea bed in a column within a block of {@code y}: a solid block with the sea's still water on it. */
    static int floor(World world,int x,int y,int z) {
        for(int dy=1;dy>=-1;dy--) {
            var at=new BlockPos(x,y+dy,z);
            var over=world.get(at.above());
            if(over.is(Blocks.WATER)&&over.getFluidState().isSource()||over.is(DryColdContent.BRINICLE)) {
                var here=world.get(at);
                if(!here.is(Blocks.WATER)&&!here.isAir()) return y+dy;
            }
        }
        return Integer.MIN_VALUE;
    }
    static int icyNeighbours(World world,int x,int y,int z) {
        int n=0;
        for(var d:Direction.Plane.HORIZONTAL)
            for(int dy=-1;dy<=1;dy++) if(world.get(new BlockPos(x+d.getStepX(),y+dy,z+d.getStepZ())).is(Blocks.ICE)) {n++;break;}
        return n;
    }
}
