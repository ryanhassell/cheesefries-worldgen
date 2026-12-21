package org.realisticworldgen.fabric;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.shapes.VoxelShape;

/** PF-W2B. One to four caddis cases lying on a river bed, in the {@link CountedLitterBlock} frame (the loose pebbles form): a flat
 *  litter sprite with one tube a quadrant, waterlogged, no collision, instantly broken, no block entity.
 *
 *  <p>The block takes the look of the bed it lies on: {@link #BED} (sand, gravel or black sand) names which of three tiles it
 *  wears, and is set from the block under it, at worldgen and at placement alike. No property says anything about what the bed
 *  holds: a case is not a probe (design/prospecting-fauna/caddis_cases.md, rule zero).
 *
 *  <p>{@link #PLACED} is false for the world's own cases and true for one a player laid. A placed case does not regrow and
 *  remembers how many of the placed items had flecks. Natural cases always store zero. Only a player's harvest of a
 *  natural case can reveal gold in the recovered tubes ({@link CaddisGold}).
 *
 *  <p>Regrow: a natural case on a random tick may lay one more in an empty column within {@value #REACH} blocks, only where
 *  {@link CaddisContent#belongs} (the worldgen column hash) names the column and the local blocks say water, host bed and sky
 *  ({@link CaddisContent#regrowCell}). It reads no planet model. */
public final class CaddisBlock extends CountedLitterBlock {
    public static final IntegerProperty TUBES=IntegerProperty.create("tubes",1,MAX);
    public static final EnumProperty<CaddisContent.Bed> BED=EnumProperty.create("bed",CaddisContent.Bed.class);
    public static final BooleanProperty PLACED=BooleanProperty.create("placed");
    static final IntegerProperty STORED_FLECKS=IntegerProperty.create("stored_flecks",0,MAX);
    /** How far from a living case a new one may be laid, in blocks. */
    static final int REACH=2;
    /** A random tick regrows with this chance in {@value}: about a case in a living neighbourhood every ten minutes of play. */
    static final int REGROW_ODDS=8;
    private static final VoxelShape[] SHAPES={Block.column(16,0,1),Block.column(16,0,1),Block.column(16,0,1),Block.column(16,0,1)};

    public CaddisBlock(Properties properties) {
        super(properties,SHAPES);
        // A boolean property's first value is true: the world's case is natural, so the default must say so.
        registerDefaultState(defaultBlockState().setValue(PLACED,false).setValue(STORED_FLECKS,0));
    }
    @Override IntegerProperty count() {return TUBES;}

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(BED,PLACED,STORED_FLECKS);
    }

    /** A placed case wears the look of the ground it is laid on and is marked placed; one laid onto a cell of cases deepens it. */
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        var state=super.getStateForPlacement(context);
        if(state==null) return null;
        var level=context.getLevel();
        return placed(state,level.getBlockState(context.getClickedPos()),level.getBlockState(context.getClickedPos().below()),
                CaddisGold.marked(context.getItemInHand()));
    }

    /** The state a player's case takes: {@code laid} (count and water from {@link CountedLitterBlock}), the bed look of the cell it deepens
     *  or of the ground {@code below}, and {@link #PLACED} true. Ground that is no host bed gives the sand look. */
    static BlockState placed(BlockState laid,BlockState existing,BlockState below,boolean flecked) {
        var bed=existing.getBlock() instanceof CaddisBlock?existing.getValue(BED):CaddisContent.bedOf(below);
        // Adding a tube retires the whole cell from regrowth. The untouched natural tubes stay plain.
        int stored=existing.getBlock() instanceof CaddisBlock&&existing.getValue(PLACED)
                ?Math.min(existing.getValue(TUBES),existing.getValue(STORED_FLECKS)):0;
        return laid.setValue(BED,bed==null?CaddisContent.Bed.SAND:bed).setValue(PLACED,true)
                .setValue(STORED_FLECKS,Math.min(laid.getValue(TUBES),stored+(flecked?1:0)));
    }

    @Override protected List<ItemStack> getDrops(BlockState state,LootParams.Builder params) {
        return CaddisGold.drops(state,super.getDrops(state,params),()->CaddisGold.collect(state,params));
    }

    /** A natural case that has lost its water (a bucket, a sponge) pops: it is a thing of the bed of a stream. */
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighbourPos,BlockState neighbour,RandomSource random) {
        if(!state.getValue(PLACED)&&!state.getValue(WATERLOGGED)) return Blocks.AIR.defaultBlockState();
        return super.updateShape(state,level,ticks,pos,direction,neighbourPos,neighbour,random);
    }

    @Override protected boolean isRandomlyTicking(BlockState state) {return !state.getValue(PLACED);}

    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        if(state.getValue(PLACED)||random.nextInt(REGROW_ODDS)!=0) return;
        int dx=random.nextInt(2*REACH+1)-REACH,dz=random.nextInt(2*REACH+1)-REACH;
        if(dx==0&&dz==0) return;
        var cells=new CaddisContent.Cells() {
            private final BlockPos.MutableBlockPos at=new BlockPos.MutableBlockPos();
            @Override public BlockState get(int x,int y,int z) {return level.getBlockState(at.set(x,y,z));}
            @Override public boolean sky(int x,int y,int z) {return level.canSeeSky(at.set(x,y,z));}
        };
        var target=CaddisContent.regrowCell(cells,level.getSeed(),pos.getX()+dx,pos.getY(),pos.getZ()+dz);
        if(target==null) return;
        long seed=level.getSeed();
        level.setBlock(new BlockPos(target.x(),target.y(),target.z()),defaultBlockState().setValue(BED,target.bed()).setValue(WATERLOGGED,true)
                .setValue(TUBES,CaddisContent.count(seed,target.x(),target.z())),Block.UPDATE_CLIENTS);
    }
}
