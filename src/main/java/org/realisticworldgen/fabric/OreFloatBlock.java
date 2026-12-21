package org.realisticworldgen.fabric;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.core.Registry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.realisticworldgen.planet.Deposits.Ore;

import java.util.EnumMap;
import java.util.Map;

/** Natural fragments. There is deliberately no block item to place and roll again. */
final class OreFloatBlock extends CountedLitterBlock {
    static final IntegerProperty PIECES=IntegerProperty.create("pieces",1,MAX);
    // The largest fragment is present even at one piece. Include the raised cap in its hitbox.
    private static final VoxelShape PILE=Block.column(16,0,3);
    private static final VoxelShape[] SHAPES={PILE,PILE,PILE,PILE};
    private static final Map<Ore,OreFloatBlock> BLOCKS=new EnumMap<>(Ore.class);

    private OreFloatBlock(Identifier id) {
        super(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id))
                .mapColor(MapColor.STONE).noCollision().noOcclusion().instabreak()
                .sound(BlockSoundSets.GRAVEL).pushReaction(PushReaction.POPPED),SHAPES);
    }
    @Override IntegerProperty count() {return PIECES;}

    static void register() {
        for(var ore:Ore.values()) {
            if(!HillsideFloat.carries(ore)) continue;
            var id=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"ore_float_"+ore.id());
            var block=new OreFloatBlock(id);
            Registry.register(BuiltInRegistries.BLOCK,id,block);
            BLOCKS.put(ore,block);
        }
    }

    static OreFloatBlock of(Ore ore) {return BLOCKS.get(ore);}

    /** Even a piece that yielded ordinary flint was a field observation. Award on harvest,
     *  never on any flint pickup. The advancement manager persists this once per player. */
    @Override public void playerDestroy(ServerLevel level,ServerPlayer player,BlockPos pos,BlockState state,
                                        BlockEntity entity,ItemStack tool) {
        super.playerDestroy(level,player,pos,state,entity,tool);
        note(level,player,"root");
        note(level,player,"float");
        if(this==of(Ore.JADE)) note(level,player,"jade_float");
    }

    private static void note(ServerLevel level,ServerPlayer player,String path) {
        var id=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"prospecting/"+path);
        var entry=level.getServer().getAdvancements().get(id);
        if(entry!=null&&entry.value().criteria().containsKey("collected_float"))
            player.getAdvancements().award(entry,"collected_float");
    }

    @Override protected InteractionResult useItemOn(ItemStack stack,BlockState state,Level level,BlockPos pos,
                                                     Player player,InteractionHand hand,BlockHitResult hit) {
        if(StreakTesting.use(stack,state,pos,player,hand)) return InteractionResult.SUCCESS;
        return super.useItemOn(stack,state,level,pos,player,hand,hit);
    }
}
