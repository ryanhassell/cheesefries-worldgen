package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.BrushableBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BrushableBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.phys.BlockHitResult;

/** A river sediment with gold in it (RIVER-GOLD 3.1): a vanilla {@link BrushableBlock} that turns into its plain host when brushed.
 *
 *  Sand, red sand, gravel and black sand fall and break on landing exactly as vanilla suspicious sand does (the find is lost);
 *  mud, clay and cobblestone are {@code settled} and never fall, because their hosts never do. A block with no entity (placed by a
 *  player, set by a command, or made lazily by the game) starts with its default table, so a gilded block never brushes to nothing. */
public class GildedBlock extends BrushableBlock {
    private static final Direction[] GLINT_ORDER={Direction.UP,Direction.NORTH,Direction.SOUTH,Direction.EAST,Direction.WEST,Direction.DOWN};

    // Only the seven river hosts have a dense look. Marmot gravel keeps its original four states.
    static final BooleanProperty RICH=BooleanProperty.create("rich");

    static final class River extends GildedBlock {
        River(Block host,SoundEvent brush,SoundEvent done,boolean settled,ResourceKey<LootTable> table,Properties properties) {
            super(host,brush,done,settled,table,properties);
            registerDefaultState(defaultBlockState().setValue(RICH,false));
        }

        // Creative pick-with-data carries the exact natural loot seed back to the original
        // position. Keep that payout intact, but never use the copy as river evidence.
        private static final String COPIED=RealisticWorldgen.ID+":copied_placer";

        @Override public void setPlacedBy(Level level,BlockPos pos,BlockState state,LivingEntity by,ItemStack stack) {
            super.setPlacedBy(level,pos,state,by,stack);
            var carried=stack.get(DataComponents.BLOCK_ENTITY_DATA);
            if(level instanceof ServerLevel&&carried!=null
                    &&level.getBlockEntity(pos) instanceof BrushableBlockEntity entity) {
                // BlockItem merged the picked data onto the host default. A pending table wins
                // over "item" on load, so an already brushed silver nugget would be rolled again.
                if(stack.is(asItem())&&carried.type()==entity.getType()&&!entity.getType().onlyOpCanSetNbt()) {
                    var tag=carried.copyTagWithoutId();
                    if(resolvedSilver(tag)&&entity.getItem().isEmpty())
                        entity.loadCustomOnly(TagValueInput.create(ProblemReporter.DISCARDING,level.registryAccess(),tag));
                }
                entity.setComponents(markCopy(entity.components()));
                entity.setChanged();
            }
        }

        // Only vanilla's single unmodified, resolved silver find. No mixed table or custom loot.
        static boolean resolvedSilver(CompoundTag tag) {
            if(tag.size()!=1) return false;
            var item=tag.getCompoundOrEmpty("item");
            return item.size()==2&&item.getIntOr("count",0)==1
                    &&(RealisticWorldgen.ID+":silver_nugget").equals(item.getStringOr("id",""));
        }

        static DataComponentMap markCopy(DataComponentMap components) {
            var data=components.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY);
            return DataComponentMap.builder().addAll(components).set(DataComponents.CUSTOM_DATA,
                    data.update(tag->tag.putBoolean(COPIED,true))).build();
        }

        static boolean copied(DataComponentMap components) {
            var data=components.get(DataComponents.CUSTOM_DATA);
            return data!=null&&data.copyTag().getBooleanOr(COPIED,false);
        }

        @Override protected InteractionResult useItemOn(ItemStack stack,BlockState state,Level level,BlockPos pos,
                                                        Player player,InteractionHand hand,BlockHitResult hit) {
            if(GildedFind.use(stack,state,pos,player,hand,hit)) return InteractionResult.SUCCESS;
            return super.useItemOn(stack,state,level,pos,player,hand,hit);
        }

        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(RICH);
        }
    }

    private final boolean settled;
    private final ResourceKey<LootTable> defaultTable;

    public GildedBlock(Block host,SoundEvent brush,SoundEvent done,boolean settled,ResourceKey<LootTable> defaultTable,Properties properties) {
        super(host,brush,done,properties);
        this.settled=settled;this.defaultTable=defaultTable;
    }

    /** Placed by a player, set by a command, or made lazily for a block that carries no entity: the entity starts with the block's
     *  default table. A saved entity loads its own NBT through the type's factory and never calls this. */
    @Override public BlockEntity newBlockEntity(BlockPos pos,BlockState state) {
        var entity=new BrushableBlockEntity(pos,state);
        entity.setLootTable(defaultTable,Mth.getSeed(pos));
        return entity;
    }

    /** A settled host keeps vanilla's 40-tick dust reset and nothing else: it never schedules a fall. */
    @Override public void tick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        if(!settled) {super.tick(state,level,pos,random);return;}
        if(level.getBlockEntity(pos) instanceof BrushableBlockEntity entity) entity.checkReset(level);
    }

    /** Client only. Vanilla's falling dust for falling hosts, then one amber glint in 24 calls on the first face (up, the four
     *  sides, down) whose neighbour is air or water, at a random point just outside it, with no velocity. Cosmetic: richness never
     *  shows here. */
    @Override public void animateTick(BlockState state,Level level,BlockPos pos,RandomSource random) {
        if(!settled) super.animateTick(state,level,pos,random);
        if(random.nextInt(24)!=0) return;
        var face=glintFace(level,pos);
        if(face==null) return;
        double x=face.getStepX()==0?pos.getX()+random.nextDouble():pos.getX()+.5+face.getStepX()*.52,
                y=face.getStepY()==0?pos.getY()+random.nextDouble():pos.getY()+.5+face.getStepY()*.52,
                z=face.getStepZ()==0?pos.getZ()+random.nextDouble():pos.getZ()+.5+face.getStepZ()*.52;
        level.addParticle(ParticleTypes.WAX_ON,x,y,z,0,0,0);
    }

    /** The first face of the block, in glint order, whose neighbour is air or water; null when it is buried. */
    static Direction glintFace(Level level,BlockPos pos) {
        for(var face:GLINT_ORDER) {
            var neighbour=level.getBlockState(pos.relative(face));
            if(neighbour.isAir()||neighbour.getFluidState().is(FluidTags.WATER)) return face;
        }
        return null;
    }

    public boolean settled() {return settled;}
    public ResourceKey<LootTable> defaultTable() {return defaultTable;}
}
