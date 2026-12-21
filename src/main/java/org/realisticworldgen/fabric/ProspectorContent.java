package org.realisticworldgen.fabric;

import com.google.common.collect.ImmutableSet;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.Set;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.TradeSet;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

final class ProspectorContent {
    private ProspectorContent() {}

    static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}
    private static final Identifier TABLE_ID=id("prospecting_table");
    static final ResourceKey<VillagerProfession> PROFESSION=ResourceKey.create(Registries.VILLAGER_PROFESSION,id("prospector"));
    static final ResourceKey<PoiType> SITE=ResourceKey.create(Registries.POINT_OF_INTEREST_TYPE,TABLE_ID);
    static final Block TABLE=new Block(BlockBehaviour.Properties.ofFullCopy(Blocks.CARTOGRAPHY_TABLE)
            .setId(ResourceKey.create(Registries.BLOCK,TABLE_ID))) {
        @Override protected InteractionResult useItemOn(ItemStack stack,BlockState state,Level level,BlockPos pos,
                                                         Player player,InteractionHand hand,BlockHitResult hit) {
            if(SurveyOrder.use(stack,player,hand,pos)) return InteractionResult.SUCCESS;
            if(PanChart.use(stack,player,hand)) return InteractionResult.SUCCESS;
            var lead=SurveyTable.lead(stack);
            if(lead==null) {
                if(ProspectorGuide.use(stack,player,hand)) return InteractionResult.SUCCESS;
                return super.useItemOn(stack,state,level,pos,player,hand,hit);
            }
            if(player instanceof ServerPlayer server&&!server.getCooldowns().isOnCooldown(stack)) {
                server.getCooldowns().addCooldown(stack,SurveyTable.COOLDOWN);
                boolean note=SurveyNotes.writing(hand,server.getOffhandItem(),server.isSpectator());
                server.sendOverlayMessage(SurveyTable.check(server,pos,stack,lead,note));
            }
            return InteractionResult.SUCCESS;
        }

        @Override protected InteractionResult useWithoutItem(BlockState state,Level level,BlockPos pos,Player player,BlockHitResult hit) {
            if(player instanceof ServerPlayer server)
                server.sendOverlayMessage(Component.translatable(player.isShiftKeyDown()
                        ?"message."+RealisticWorldgen.ID+".prospecting_table.restock"
                        :SurveyOrder.KEY+(player.getMainHandItem().is(Items.COMPASS)?"sample":"hint")));
            return InteractionResult.SUCCESS;
        }
    };

    static void register() {
        registerTypes();
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.FUNCTIONAL_BLOCKS).register(tab->tab.accept(TABLE));
        ServerLifecycleEvents.SERVER_STARTING.register(server->ProspectorHouses.install(server.registryAccess()));
    }

    static void registerTypes() {
        Registry.register(BuiltInRegistries.BLOCK,TABLE_ID,TABLE);
        var item=new BlockItem(TABLE,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,TABLE_ID))
                .useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,TABLE_ID,item);
        item.registerBlocks(Item.BY_BLOCK,item);
        PoiTypes.register(SITE,Set.of(TABLE.defaultBlockState()),1,1);
        var levels=new Int2ObjectOpenHashMap<ResourceKey<TradeSet>>();
        for(int level=1;level<=5;level++)
            levels.put(level,ResourceKey.create(Registries.TRADE_SET,id("prospector/level_"+level)));
        Registry.register(BuiltInRegistries.VILLAGER_PROFESSION,PROFESSION,new VillagerProfession(
                Component.translatable("entity."+RealisticWorldgen.ID+".villager.prospector"),
                h->h.is(SITE),h->h.is(SITE),ImmutableSet.of(),ImmutableSet.of(),SoundEvents.VILLAGER_WORK_CARTOGRAPHER,levels));
        Registry.register(BuiltInRegistries.LOOT_FUNCTION_TYPE,id("prospecting_map"),ProspectingMap.CODEC);
    }
}
