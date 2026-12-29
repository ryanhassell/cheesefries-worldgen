package org.realisticworldgen.fabric;

import java.util.List;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.CartographyTableMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.saveddata.maps.MapDecorationTypes;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.planet.Deposits.Ore;

public class AtlasCartographyGameTests {
    private static ItemStack atlas() {
        return new ItemStack(BuiltInRegistries.ITEM.getOptional(Identifier.parse("realistic_worldgen:atlas")).orElseThrow());
    }

    private static ItemStack chart(ServerLevel level,int x,int z,Ore ore) {
        var stack=new ItemStack(Items.FILLED_MAP);
        MapItem.applyNewSavedData(level,stack,x,z,(byte)1,true,true);
        ProspectingMap.chart(stack,MapItem.getSavedData(stack,level),
                new MineralSurvey.Find(ore,new BlockPos(x,80,z),10),(cx,cz)->null);
        return stack;
    }

    private static CartographyTableMenu table(GameTestHelper h,ServerPlayer owner) {
        var pos=h.absolutePos(new BlockPos(2,2,2));
        h.getLevel().setBlockAndUpdate(pos,Blocks.CARTOGRAPHY_TABLE.defaultBlockState());
        owner.snapTo(Vec3.atCenterOf(pos));
        return new CartographyTableMenu(1,owner.getInventory(),ContainerLevelAccess.create(h.getLevel(),pos));
    }

    @GameTest public void telescopePickupWithFullPackDoesNotDependOnBlockDrops(GameTestHelper h) {
        telescopePickup(h, GameType.SURVIVAL, false);
    }

    @GameTest public void telescopePickupWithFullCreativePackKeepsTheSurvivalDeposit(GameTestHelper h) {
        telescopePickup(h, GameType.CREATIVE, true);
    }

    private static void telescopePickup(GameTestHelper h, GameType pickupMode, boolean blockDrops) {
        var level = h.getLevel();
        var player = h.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        var pos = h.absolutePos(new BlockPos(2, 2, 2));
        player.snapTo(Vec3.atBottomCenterOf(pos.north()));
        var stand = BuiltInRegistries.BLOCK.getOptional(Identifier.parse("realistic_worldgen:telescope_stand")).orElseThrow();
        var scope = new ItemStack(BuiltInRegistries.ITEM.getOptional(Identifier.parse("realistic_worldgen:telescope")).orElseThrow());
        scope.set(DataComponents.CUSTOM_NAME, Component.literal("Orbit"));
        level.setBlockAndUpdate(pos, stand.defaultBlockState());
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.NORTH, pos, false);
        var hand = InteractionHand.MAIN_HAND;
        player.setItemInHand(hand, scope.copy());
        level.getBlockState(pos).useItemOn(player.getMainHandItem(), level, player, hand, hit);
        h.assertTrue(level.getBlockState(pos).getValue(TelescopeStand.MOUNTED) && player.getMainHandItem().isEmpty(),
                "Stand took one named telescope in Survival");

        player.setGameMode(pickupMode);
        var bag = player.getInventory();
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) bag.setItem(i, new ItemStack(Items.STONE, 64));
        player.setShiftKeyDown(true);
        var rules = level.getGameRules();
        boolean previous = rules.get(GameRules.BLOCK_DROPS);
        try {
            rules.set(GameRules.BLOCK_DROPS, blockDrops, level.getServer());
            var use = UseBlockCallback.EVENT.invoker();
            h.assertTrue(use.interact(player, level, hand, hit).consumesAction(), "Sneak-use retrieves the scope");
            use.interact(player, level, hand, hit);
        } finally {
            rules.set(GameRules.BLOCK_DROPS, previous, level.getServer());
        }

        var returned = level.getEntitiesOfClass(ItemEntity.class, player.getBoundingBox().inflate(3),
                e -> e.getItem().is(scope.getItem()));
        h.assertTrue(!level.getBlockState(pos).getValue(TelescopeStand.MOUNTED)
                && bag.countItem(Items.STONE) == Inventory.INVENTORY_SIZE * 64 && bag.countItem(scope.getItem()) == 0,
                "Stand empty and all player slots preserved");
        h.assertTrue(returned.size() == 1 && ItemStack.matches(scope, returned.getFirst().getItem()),
                "Exactly one original telescope returned after repeat use");
        h.succeed();
    }

    @GameTest public void disconnectDuringAtlasImportReturnsOnlyOwnedItems(GameTestHelper h) {
        for(boolean take:new boolean[]{false,true}) {
            var player=h.makeMockServerPlayerInLevel();
            var menu=table(h,player);
            player.containerMenu=menu;
            var original=chart(h.getLevel(),256,-256,Ore.COPPER);
            var book=AtlasProspects.append(atlas(),new SurveyTable.Lead(Ore.RUBY,81,33));
            book.set(DataComponents.CUSTOM_NAME,Component.literal("Field notes"));
            menu.getSlot(0).set(original.copy());
            menu.getSlot(1).set(book.copy());
            var result=menu.getSlot(2).getItem().copy();
            h.assertTrue(AtlasProspects.marks(result).size()==2,"one existing and one pending mark");
            if(take)menu.clicked(2,0,ContainerInput.PICKUP,player);
            h.assertTrue(take?ItemStack.matches(menu.getCarried(),result):menu.getCarried().isEmpty(),"import state");
            player.disconnect();
            h.assertTrue(player.containerMenu==player.inventoryMenu&&menu.getCarried().isEmpty()
                    &&!menu.getSlot(0).hasItem()&&!menu.getSlot(1).hasItem(),"empty before save");
            menu.removed(player);
            var bag=player.getInventory();
            h.assertTrue(bag.countItem(Items.FILLED_MAP)==1&&bag.countItem(book.getItem())==1
                    &&bag.getNonEquipmentItems().stream().anyMatch(s->ItemStack.matches(s,original))
                    &&bag.getNonEquipmentItems().stream().anyMatch(s->ItemStack.matches(s,take?result:book)),
                    "return chart and exactly one named Atlas, never grant the preview");
        }
        h.succeed();
    }

    @GameTest public void transcribeAndKeepChartForSurvey(GameTestHelper h) {
        var level=h.getLevel();
        var player=h.makeMockServerPlayerInLevel();
        var menu=table(h,player);
        var book=atlas();
        var name=Component.literal("Gabi's Atlas");
        book.set(DataComponents.CUSTOM_NAME,name);
        var chart=chart(level,256,-256,Ore.COPPER);
        chart.set(DataComponents.CUSTOM_NAME,Component.literal("The old mine"));
        var original=chart.copy();
        menu.getSlot(3).set(chart);
        menu.getSlot(4).set(book);
        menu.quickMoveStack(player,4);
        menu.quickMoveStack(player,3);
        h.assertTrue(AtlasProspects.isAtlas(menu.getSlot(1).getItem())&&ItemStack.matches(menu.getSlot(0).getItem(),original),
                "shift click into both slots");
        var expected=new AtlasProspects.Mark("copper",256,-256);
        h.assertTrue(AtlasProspects.marks(menu.getSlot(2).getItem()).equals(List.of(expected))
                &&AtlasProspects.marks(menu.getSlot(1).getItem()).isEmpty(),"preview leaves input unchanged");
        var result=menu.quickMoveStack(player,2);
        h.assertTrue(name.equals(result.get(DataComponents.CUSTOM_NAME))&&AtlasProspects.marks(result).equals(List.of(expected)),
                "renamed book and chart use the actual X");
        h.assertTrue(ItemStack.matches(menu.getSlot(0).getItem(),original)&&menu.getSlot(1).getItem().isEmpty()
                &&menu.getSlot(2).getItem().isEmpty(),"keep the map, take only one book");
        var ops=level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var saved=ItemStack.CODEC.encodeStart(ops,result).getOrThrow();
        var loaded=ItemStack.CODEC.parse(ops,saved).getOrThrow();
        menu.getSlot(1).set(loaded);
        h.assertTrue(menu.getSlot(2).getItem().isEmpty(),"duplicate blocked after save");
        menu.getSlot(0).set(chart(level,-512,768,Ore.GOLD));
        h.assertTrue(AtlasProspects.marks(menu.getSlot(2).getItem()).equals(List.of(expected,
                new AtlasProspects.Mark("gold",-512,768))),"a second chart keeps the earlier X");
        h.assertTrue(AtlasProspects.marks(atlas()).isEmpty(),"no marks in a different book");
        h.succeed();
    }

    @GameTest public void paperCannotSpendACheckedChartOrLeaveCopiesOnTheTray(GameTestHelper h) {
        var level=h.getLevel();
        var player=h.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        player.getInventory().clearContent();
        var menu=table(h,player);
        player.containerMenu=menu;
        var map=chart(level,256,-256,Ore.DIAMOND);
        var lead=SurveyTable.lead(map);
        SurveyNotes.save(map,lead,new SurveyTable.Sample(Blocks.DIAMOND_ORE,23,119),Component.literal("Diamond ore"));
        var note=SurveyNotes.read(map,lead);
        menu.getSlot(0).set(map.copy());
        menu.getSlot(1).set(new ItemStack(Items.MAP));
        h.assertTrue(note!=null&&ItemStack.matches(menu.getSlot(2).getItem(),map.copyWithCount(2)),"pair before swap");
        player.getInventory().setItem(0,new ItemStack(Items.PAPER));
        menu.clicked(1,0,ContainerInput.SWAP,player);
        h.assertTrue(!menu.getSlot(2).hasItem(),"paper clears the pair without offering an unusable map");
        menu.clicked(2,0,ContainerInput.PICKUP,player);
        menu.clicked(2,0,ContainerInput.QUICK_MOVE,player);
        h.assertTrue(menu.getCarried().isEmpty()&&player.getInventory().countItem(Items.FILLED_MAP)==0
                &&player.getInventory().getItem(0).is(Items.MAP)&&menu.getSlot(1).getItem().is(Items.PAPER)
                &&ItemStack.matches(menu.getSlot(0).getItem(),map),"refused zoom preserves all inputs");
        menu.clicked(1,0,ContainerInput.SWAP,player);
        menu.clicked(2,0,ContainerInput.PICKUP,player);
        var copies=menu.getCarried();
        h.assertTrue(ItemStack.matches(copies,map.copyWithCount(2))&&note.equals(SurveyNotes.read(copies,lead))
                &&!menu.getSlot(0).hasItem()&&!menu.getSlot(1).hasItem()&&player.getInventory().getItem(0).is(Items.PAPER)
                &&AtlasProspects.marks(AtlasProspects.transcribe(copies,atlas(),level)).size()==1,
                "blank map still makes two usable copies and returns the paper");
        h.succeed();
    }

    @GameTest public void onlySurveyChartsRefusePaperInBothWorkshops(GameTestHelper h) {
        var level=h.getLevel();
        var menu=table(h,h.makeMockServerPlayerInLevel());
        var map=chart(level,256,-256,Ore.COPPER);
        var ordinary=map.copy();
        ordinary.remove(DataComponents.MAP_DECORATIONS);
        menu.getSlot(1).set(new ItemStack(Items.PAPER));
        for(var input:List.of(ordinary,map,ordinary)) {
            boolean allowed=input==ordinary;
            menu.getSlot(0).set(input.copy());
            h.assertTrue(menu.getSlot(2).hasItem()==allowed,"same ID and title, only the survey X prevents scaling");
            var grid=new java.util.ArrayList<ItemStack>();
            for(int i=0;i<9;i++)grid.add(i==4?input.copy():new ItemStack(Items.PAPER));
            var recipe=level.getServer().getRecipeManager().getRecipeFor(
                    net.minecraft.world.item.crafting.RecipeType.CRAFTING,
                    net.minecraft.world.item.crafting.CraftingInput.of(3,3,grid),level);
            h.assertTrue(recipe.isPresent()==allowed,"eight-paper crafting agrees with the cartography table");
        }
        h.succeed();
    }

    @GameTest public void aFullPackCannotLockASharedSurveyBeforeCheckout(GameTestHelper h) {
        var level=h.getLevel();
        var owner=h.makeMockServerPlayerInLevel();
        var reader=h.makeMockServerPlayerInLevel();
        owner.setGameMode(GameType.SURVIVAL);
        reader.setGameMode(GameType.SURVIVAL);
        var menu=table(h,owner);
        var other=table(h,reader);
        var map=chart(level,256,-256,Ore.DIAMOND);
        var lead=SurveyTable.lead(map);
        SurveyNotes.save(map,lead,new SurveyTable.Sample(Blocks.DIAMOND_ORE,23,119),Component.literal("Diamond ore"));
        SurveyNotes.unconfirmed(map,lead);
        var note=SurveyNotes.read(map,lead);
        var bag=owner.getInventory();
        for(int i=0;i<Inventory.INVENTORY_SIZE;i++)bag.setItem(i,new ItemStack(Items.STONE,64));
        bag.setItem(0,map.copy()); // A partial stack of the source cannot receive a new locked ID.
        menu.getSlot(0).set(map.copy());
        menu.getSlot(1).set(new ItemStack(Items.GLASS_PANE));
        var preview=menu.getSlot(2).getItem().copy();
        h.assertTrue(preview.get(DataComponents.MAP_POST_PROCESSING)==net.minecraft.world.item.component.MapPostProcessing.LOCK,
                "Unlocked survey ready for glass");
        for(int i=0;i<2;i++)menu.clicked(2,0,ContainerInput.QUICK_MOVE,owner);
        h.assertTrue(ItemStack.matches(preview,menu.getSlot(2).getItem())&&ItemStack.matches(map,menu.getSlot(0).getItem())
                &&menu.getSlot(1).getItem().is(Items.GLASS_PANE)&&bag.countItem(Items.FILLED_MAP)==1,
                "Refused transfers must leave the lock pending and keep both inputs");

        other.getSlot(0).set(map.copy());
        other.getSlot(1).set(atlas());
        other.clicked(2,0,ContainerInput.PICKUP,reader);
        var shared=MapItem.getSavedData(other.getSlot(0).getItem(),level);
        int pixel=11+29*128;
        byte ink=(byte)(shared.colors[pixel]==22?26:22);
        shared.setColor(11,29,ink);
        menu.clicked(2,0,ContainerInput.PICKUP,owner);
        var locked=menu.getCarried();
        var page=MapItem.getSavedData(locked,level);
        h.assertTrue(page!=null&&page.locked&&page.colors[pixel]==ink&&page!=shared&&!shared.locked
                &&!menu.getSlot(0).hasItem()&&!menu.getSlot(1).hasItem(),"Lock the latest shared page once on actual pickup");
        var expected=new SurveyNotes.Note(lead,locked.get(DataComponents.MAP_ID).id(),note.rock(),119,21,true);
        h.assertTrue(expected.equals(SurveyNotes.read(locked,lead))&&note.equals(SurveyNotes.read(bag.getItem(0),lead)),
                "Keep both checked bands on their own IDs");
        h.assertTrue(AtlasProspects.marks(other.getCarried()).equals(List.of(new AtlasProspects.Mark("diamond",256,-256)))
                &&ItemStack.matches(map,other.getSlot(0).getItem())
                &&AtlasProspects.transcribe(locked,other.getCarried(),level).isEmpty(),"Same table, separate owners, one X across both IDs");
        h.succeed();
    }

    @GameTest public void glassPaneKeepsTheCheckedBandAndOneAtlasTarget(GameTestHelper h) {
        var level=h.getLevel();
        var player=h.makeMockServerPlayerInLevel();
        var menu=table(h,player);
        var map=chart(level,256,-256,Ore.DIAMOND);
        var lead=SurveyTable.lead(map);
        SurveyNotes.save(map,lead,new SurveyTable.Sample(Blocks.DIAMOND_ORE,23,119),Component.literal("Diamond ore"));
        SurveyNotes.unconfirmed(map,lead);
        var before=SurveyNotes.read(map,lead);
        menu.getSlot(0).set(map.copy());
        menu.getSlot(1).set(new ItemStack(Items.GLASS_PANE));
        h.assertTrue(!menu.quickMoveStack(player,2).isEmpty(),"take the locked map");
        var result=player.getInventory().getNonEquipmentItems().stream().filter(s->s.is(Items.FILLED_MAP))
                .findFirst().orElseThrow();
        var ops=level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var copy=ItemStack.CODEC.parse(ops,ItemStack.CODEC.encodeStart(ops,result).getOrThrow()).getOrThrow();
        var id=copy.get(DataComponents.MAP_ID).id();
        h.assertTrue(id!=before.id()&&MapItem.getSavedData(copy,level).locked,"vanilla made a locked copy");
        h.assertTrue(before.equals(SurveyNotes.read(map,lead))&&lead.equals(SurveyTable.lead(copy)),"keep original and X");
        var expected=new SurveyNotes.Note(lead,id,before.rock(),119,21,true);
        h.assertTrue(expected.equals(SurveyNotes.read(copy,lead)),"retain the historical band and uncertainty");
        var book=AtlasProspects.transcribe(copy,atlas(),level);
        h.assertTrue(AtlasProspects.marks(book).equals(List.of(new AtlasProspects.Mark("diamond",256,-256)))
                &&AtlasProspects.transcribe(map,book,level).isEmpty(),"one target for both IDs");
        h.succeed();
    }

    @GameTest public void unsupportedEarlierRowBlocksImportWithoutTakingEitherInput(GameTestHelper h) {
        var level=h.getLevel();
        var player=h.makeMockServerPlayerInLevel();
        var menu=table(h,player);
        var maps=chart(level,-104,-104,Ore.RUBY);
        var sample=new ItemStack(BuiltInRegistries.ITEM.getOptional(Identifier.parse("realistic_worldgen:ruby")).orElseThrow());
        h.assertTrue(SampleKnowledge.unknown(player,sample),"fresh reader has no ruby assay");
        var prior=AtlasProspects.transcribe(chart(level,256,256,Ore.GOLD),atlas(),level);
        menu.getSlot(0).set(maps);
        menu.getSlot(1).set(prior);
        h.assertTrue(AtlasProspects.marks(menu.getSlot(2).getItem()).equals(List.of(
                new AtlasProspects.Mark("gold",256,256),new AtlasProspects.Mark("ruby",-104,-104))),"exact master X");
        var broken=prior.copy();
        CustomData.update(DataComponents.CUSTOM_DATA,broken,data->{
            var list=data.getListOrEmpty("realistic_worldgen:atlas_prospects");
            var row=list.getCompoundOrEmpty(0).copy();
            row.putString("ore","unknown");
            list.add(row);
        });
        var before=broken.copy();
        var original=maps.copy();
        menu.getSlot(1).set(broken);
        h.assertTrue(menu.getSlot(2).getItem().isEmpty()&&menu.quickMoveStack(player,2).isEmpty(),"clear stale preview");
        h.assertTrue(ItemStack.matches(menu.getSlot(1).getItem(),before)
                &&ItemStack.matches(menu.getSlot(0).getItem(),original),"both inputs kept");
        h.assertTrue(SampleKnowledge.unknown(player,sample),"chart did not identify a specimen");
        h.succeed();
    }

    @GameTest public void noStaleResultsAndVanillaCopiesStillWork(GameTestHelper h) {
        var player=h.makeMockServerPlayerInLevel();
        var menu=table(h,player);
        var chart=chart(h.getLevel(),256,256,Ore.IRON);
        menu.getSlot(0).set(chart);
        menu.getSlot(1).set(atlas());
        h.assertTrue(AtlasProspects.isAtlas(menu.getSlot(2).getItem()),"valid output");
        var wrong=chart.copy();
        wrong.remove(DataComponents.MAP_DECORATIONS);
        menu.getSlot(0).set(wrong);
        h.assertTrue(menu.getSlot(2).getItem().isEmpty(),"reject ordinary map even with title");
        net.minecraft.world.level.saveddata.maps.MapItemSavedData.addTargetDecoration(
                wrong,new BlockPos(1280,60,1280),"prospect/iron",MapDecorationTypes.RED_X);
        menu.getSlot(0).set(wrong);
        h.assertTrue(menu.getSlot(2).getItem().isEmpty(),"reject off-map X");
        menu.getSlot(0).set(chart);
        menu.getSlot(1).set(new ItemStack(Items.MAP));
        var copies=menu.quickMoveStack(player,2);
        h.assertTrue(copies.is(Items.FILLED_MAP)&&copies.getCount()==2&&menu.getSlot(0).getItem().isEmpty()
                &&menu.getSlot(1).getItem().isEmpty(),"vanilla map cloning unchanged");
        h.succeed();
    }

    @GameTest public void swappingInAChartWithoutSavedPaperCannotSpendItOnThePreviousCopies(GameTestHelper h) {
        var level=h.getLevel();
        var player=h.makeMockServerPlayerInLevel();
        var menu=table(h,player);
        var inv=player.getInventory();
        var original=chart(level,256,-256,Ore.COPPER);
        var imported=chart(level,-256,256,Ore.DIAMOND);
        // A transferred stack still has its X and ID but no corresponding map in this level.
        imported.set(DataComponents.MAP_ID,level.getFreeMapId());
        h.assertTrue(SurveyTable.lead(imported)!=null&&MapItem.getSavedData(imported,level)==null,"missing saved map");
        inv.setItem(0,imported.copy());
        inv.setItem(1,atlas());
        menu.getSlot(0).set(original.copy());
        menu.getSlot(1).set(new ItemStack(Items.MAP));
        h.assertTrue(ItemStack.matches(original.copyWithCount(2),menu.getSlot(2).getItem()),"two copper copies");

        menu.clicked(0,0,ContainerInput.SWAP,player);
        h.assertTrue(!menu.getSlot(2).hasItem(),"old copies cleared on hotbar swap");
        menu.clicked(2,0,ContainerInput.PICKUP,player);
        menu.clicked(2,0,ContainerInput.QUICK_MOVE,player);
        h.assertTrue(menu.getCarried().isEmpty()&&ItemStack.matches(original,inv.getItem(0))
                &&ItemStack.matches(imported,menu.getSlot(0).getItem())
                &&ItemStack.matches(new ItemStack(Items.MAP),menu.getSlot(1).getItem()),"both inputs retained");

        menu.clicked(1,1,ContainerInput.SWAP,player);
        h.assertTrue(!menu.getSlot(2).hasItem()&&AtlasProspects.isAtlas(menu.getSlot(1).getItem()),"no stale import");
        menu.clicked(0,0,ContainerInput.SWAP,player);
        menu.clicked(2,0,ContainerInput.PICKUP,player);
        h.assertTrue(AtlasProspects.marks(menu.getCarried()).equals(List.of(new AtlasProspects.Mark("copper",256,-256)))
                &&ItemStack.matches(original,menu.getSlot(0).getItem())&&!menu.getSlot(1).hasItem()
                &&ItemStack.matches(imported,inv.getItem(0))&&inv.getItem(1).is(Items.MAP),"one import keeps both charts");
        h.succeed();
    }

    @GameTest public void swappedAtlasReturnsCheckedOutBookOnceOnFullClose(GameTestHelper h) {
        swappedBooks(h,false);
    }

    @GameTest public void swappedAtlasPaysOnceOnRepeatedShift(GameTestHelper h) {
        swappedBooks(h,true);
    }

    private static void swappedBooks(GameTestHelper h,boolean quick) {
        var player=h.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        var menu=table(h,player);
        player.containerMenu=menu;
        var bag=player.getInventory();
        var copper=chart(h.getLevel(),256,-256,Ore.COPPER);
        var gold=chart(h.getLevel(),-512,768,Ore.GOLD);
        var quarry=AtlasProspects.append(atlas(),SurveyTable.lead(gold));
        var coast=AtlasProspects.append(atlas(),SurveyTable.lead(copper));
        quarry.set(DataComponents.CUSTOM_NAME,Component.literal("Quarry"));
        coast.set(DataComponents.CUSTOM_NAME,Component.literal("Coast"));
        var first=new AtlasProspects.Mark("copper",256,-256);
        var second=new AtlasProspects.Mark("gold",-512,768);
        int max=copper.getMaxStackSize();
        for(int i=0;i<Inventory.INVENTORY_SIZE;i++)bag.setItem(i,new ItemStack(Items.STONE,64));
        bag.setItem(1,gold.copy());
        bag.setItem(2,coast.copy());
        bag.setItem(6,copper.copyWithCount(max-2));
        menu.getSlot(0).set(copper.copyWithCount(3));
        menu.getSlot(1).set(quarry.copy());
        var expected=menu.getSlot(2).getItem().copy();
        h.assertTrue(AtlasProspects.marks(expected).equals(List.of(second,first))
                &&quarry.getHoverName().equals(expected.getHoverName()),"Initial named book and both Xs");

        for(int i=0;i<4;i++)menu.clicked(2,0,ContainerInput.QUICK_MOVE,player);
        h.assertTrue(ItemStack.matches(quarry,menu.getSlot(1).getItem())
                &&ItemStack.matches(expected,menu.getSlot(2).getItem()),"Blocked transfers keep the input and preview");
        menu.clicked(0,1,ContainerInput.SWAP,player);
        h.assertTrue(!menu.getSlot(2).hasItem(),"Quarry already contains gold");
        menu.clicked(2,0,ContainerInput.QUICK_MOVE,player);
        menu.clicked(1,2,ContainerInput.SWAP,player);
        var preview=menu.getSlot(2).getItem();
        h.assertTrue(AtlasProspects.marks(preview).equals(List.of(first,second))
                &&coast.getHoverName().equals(preview.getHoverName()),"Preview follows both replacements");
        menu.clicked(0,1,ContainerInput.SWAP,player);
        h.assertTrue(!menu.getSlot(2).hasItem(),"Coast already contains copper");
        menu.clicked(1,2,ContainerInput.SWAP,player);
        h.assertTrue(ItemStack.matches(expected,menu.getSlot(2).getItem()),"Restored original preview");

        if(quick) {
            bag.setItem(8,ItemStack.EMPTY);
            for(int i=0;i<6;i++)menu.clicked(2,0,ContainerInput.QUICK_MOVE,player);
        } else menu.clicked(2,0,ContainerInput.PICKUP,player);
        h.assertTrue(ItemStack.matches(expected,quick?bag.getItem(8):menu.getCarried())
                &&ItemStack.matches(menu.getSlot(0).getItem(),copper.copyWithCount(3))
                &&!menu.getSlot(1).hasItem()&&!menu.getSlot(2).hasItem(),"One checkout retains all three charts");
        player.closeContainer();
        menu.removed(player);
        h.assertTrue(menu.getCarried().isEmpty()&&!menu.getSlot(0).hasItem()
                &&ItemStack.matches(bag.getItem(6),copper.copyWithCount(max))
                &&ItemStack.matches(bag.getItem(1),gold)&&ItemStack.matches(bag.getItem(2),coast)
                &&bag.countItem(quarry.getItem())==(quick?2:1),"Fill two spaces and leave the other pair untouched");
        var drops=h.getLevel().getEntitiesOfClass(ItemEntity.class,player.getBoundingBox().inflate(3),
                e->AtlasProspects.isAtlas(e.getItem())||e.getItem().is(Items.FILLED_MAP));
        h.assertTrue(drops.size()==(quick?1:2)
                &&drops.stream().filter(e->ItemStack.matches(e.getItem(),copper)).count()==1
                &&drops.stream().filter(e->ItemStack.matches(e.getItem(),expected)).count()==(quick?0:1),
                "Only the third chart and any cursor book may overflow, once each");
        h.succeed();
    }

    @GameTest public void lastSurveyShiftReturnsUnusedSuppliesBeforeDisconnect(GameTestHelper h) {
        for (boolean lock : new boolean[]{false, true}) {
            var player = h.makeMockServerPlayerInLevel();
            player.setGameMode(GameType.SURVIVAL);
            var menu = table(h, player);
            player.containerMenu = menu;
            var bag = player.getInventory();
            var map = chart(h.getLevel(), 256, -256, Ore.COPPER);
            var payment = new ItemStack(lock ? Items.GLASS_PANE : Items.MAP, 3);
            payment.set(DataComponents.CUSTOM_NAME, Component.literal("Survey supplies"));
            for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) bag.setItem(i, new ItemStack(Items.STONE, 64));
            bag.setItem(0, lock ? ItemStack.EMPTY : map.copyWithCount(62));
            bag.setItem(6, payment.copyWithCount(62));
            menu.getSlot(0).set(map.copy());
            menu.getSlot(1).set(payment.copy());
            for (int i = 0; i < 2; i++) menu.clicked(2, 0, ContainerInput.QUICK_MOVE, player);
            h.assertTrue(!menu.getSlot(0).hasItem() && !menu.getSlot(2).hasItem() && menu.getCarried().isEmpty()
                    && ItemStack.matches(payment.copyWithCount(2), menu.getSlot(1).getItem()),
                    "Only two spare supplies remain after taking the last survey");
            player.disconnect();
            h.assertTrue(player.containerMenu == player.inventoryMenu && !menu.getSlot(1).hasItem()
                    && ItemStack.matches(payment.copyWithCount(64), bag.getItem(6)),
                    "Return named change before saving even without a free slot");
            menu.removed(player);
            var result = bag.getItem(0);
            h.assertTrue(bag.countItem(payment.getItem()) == 64 && bag.countItem(Items.FILLED_MAP) == (lock ? 1 : 64)
                    && SurveyTable.lead(map).equals(SurveyTable.lead(result))
                    && (lock ? MapItem.getSavedData(result, h.getLevel()).locked : ItemStack.matches(map.copyWithCount(64), result)),
                    "One lock or one complete pair, with the same X and no second charge");
        }
        h.succeed();
    }

    @GameTest public void spareBlankProtectionFollowsOnlyThePaidSurveyStack(GameTestHelper h) {
        var player = h.makeMockServerPlayerInLevel();
        var menu = table(h, player);
        player.containerMenu = menu;
        var chart = chart(h.getLevel(), 256, -256, Ore.GOLD);
        var plain = chart.copy();
        plain.remove(DataComponents.MAP_DECORATIONS);
        menu.getSlot(0).set(chart);
        menu.getSlot(1).set(new ItemStack(Items.MAP, 3));
        menu.clicked(2, 0, ContainerInput.QUICK_MOVE, player);
        h.assertTrue(FieldTransfers.active(menu), "Paid survey with change");
        player.getInventory().setItem(4, new ItemStack(Items.MAP, 2));
        menu.clicked(1, 4, ContainerInput.SWAP, player);
        h.assertTrue(!FieldTransfers.active(menu), "Identical replacement blanks do not belong to the prior survey");
        menu.getSlot(0).set(plain);
        menu.clicked(2, 0, ContainerInput.QUICK_MOVE, player);
        h.assertTrue(!FieldTransfers.active(menu) && menu.getSlot(1).getItem().getCount() == 1
                && player.getInventory().countItem(Items.FILLED_MAP) == 4, "Ordinary copy stays vanilla");
        h.succeed();
    }

    @GameTest public void cursorSurveyChangeSurvivesDisconnectAfterAtlasImport(GameTestHelper h) {
        checkSurveyChangeDisconnect(h, false);
    }

    @GameTest public void returnedSurveyChangeSurvivesDisconnectAfterAtlasImport(GameTestHelper h) {
        checkSurveyChangeDisconnect(h, true);
    }

    private static void checkSurveyChangeDisconnect(GameTestHelper h, boolean putBack) {
        for (boolean lock : new boolean[]{false, true}) {
            var player = h.makeMockServerPlayerInLevel();
            player.setGameMode(GameType.SURVIVAL);
            var menu = table(h, player);
            player.containerMenu = menu;
            var bag = player.getInventory();
            var map = chart(h.getLevel(), 256, -256, Ore.COPPER);
            var supplies = new ItemStack(lock ? Items.GLASS_PANE : Items.MAP, 3);
            supplies.set(DataComponents.CUSTOM_NAME, Component.literal("Spare supplies"));
            menu.getSlot(0).set(map.copy());
            menu.getSlot(1).set(atlas());
            var book = menu.getSlot(2).getItem().copy();
            menu.clicked(2, 0, ContainerInput.QUICK_MOVE, player);
            h.assertTrue(ItemStack.matches(map, menu.getSlot(0).getItem()) && !menu.getSlot(1).hasItem()
                    && AtlasProspects.marks(book).equals(List.of(new AtlasProspects.Mark("copper", 256, -256))),
                    "Import leaves the survey available to copy or lock");
            menu.getSlot(1).set(supplies.copy());
            for (int i = 0; i < 2; i++) menu.clicked(2, 0, ContainerInput.QUICK_MOVE, player);
            menu.clicked(1, 0, ContainerInput.PICKUP, player);
            var change = supplies.copyWithCount(2);
            h.assertTrue(ItemStack.matches(change, menu.getCarried()) && !menu.getSlot(0).hasItem()
                    && !menu.getSlot(1).hasItem() && !menu.getSlot(2).hasItem(), "Only the cursor holds change");
            if (putBack) {
                menu.clicked(1, 0, ContainerInput.PICKUP, player);
                h.assertTrue(menu.getCarried().isEmpty() && ItemStack.matches(change, menu.getSlot(1).getItem()),
                        "Both named spares are back in the additional slot");
            }
            player.disconnect();
            h.assertTrue(player.containerMenu == player.inventoryMenu && menu.getCarried().isEmpty()
                    && !menu.getSlot(1).hasItem()
                    && bag.getNonEquipmentItems().stream().anyMatch(s -> ItemStack.matches(change, s)),
                    "Bank the named leftovers before the disconnect save");
            menu.removed(player);
            h.assertTrue(bag.countItem(supplies.getItem()) == 2 && bag.countItem(Items.FILLED_MAP) == (lock ? 1 : 2)
                    && bag.countItem(book.getItem()) == 1 && bag.getNonEquipmentItems().stream().anyMatch(s -> ItemStack.matches(book, s)),
                    "Exactly one Atlas, the checked-out maps and two spares");
        }
        h.succeed();
    }

    @GameTest public void draggingSurveyChangePreservesBothTrayAndCursorOnDisconnect(GameTestHelper h) {
        for (boolean lock : new boolean[]{false, true}) {
            var player = h.makeMockServerPlayerInLevel();
            player.setGameMode(GameType.SURVIVAL);
            var menu = table(h, player);
            player.containerMenu = menu;
            var supplies = new ItemStack(lock ? Items.GLASS_PANE : Items.MAP, 6);
            supplies.set(DataComponents.CUSTOM_NAME, Component.literal("Spare supplies"));
            menu.getSlot(0).set(chart(h.getLevel(), 256, -256, Ore.COPPER));
            menu.getSlot(1).set(supplies.copy());
            menu.clicked(2, 0, ContainerInput.QUICK_MOVE, player);
            menu.clicked(1, 1, ContainerInput.PICKUP, player);
            // Right drag one back into the tray and one into an empty hotbar slot.
            menu.clicked(-999, CartographyTableMenu.getQuickcraftMask(0, 1), ContainerInput.QUICK_CRAFT, player);
            menu.clicked(1, CartographyTableMenu.getQuickcraftMask(1, 1), ContainerInput.QUICK_CRAFT, player);
            menu.clicked(32, CartographyTableMenu.getQuickcraftMask(1, 1), ContainerInput.QUICK_CRAFT, player);
            menu.clicked(-999, CartographyTableMenu.getQuickcraftMask(2, 1), ContainerInput.QUICK_CRAFT, player);
            var bag = player.getInventory();
            h.assertTrue(ItemStack.matches(menu.getCarried(), supplies.copyWithCount(1))
                    && ItemStack.matches(menu.getSlot(1).getItem(), supplies.copyWithCount(3))
                    && ItemStack.matches(bag.getItem(2), supplies.copyWithCount(1)), "One on the cursor, three in the tray, one banked");
            player.disconnect();
            h.assertTrue(player.containerMenu == player.inventoryMenu && menu.getCarried().isEmpty()
                    && !menu.getSlot(1).hasItem() && bag.countItem(supplies.getItem()) == 5,
                    "All five named spares must be banked before the disconnect save");
            menu.removed(player);
            h.assertTrue(bag.countItem(Items.FILLED_MAP) == (lock ? 1 : 2) && bag.countItem(supplies.getItem()) == 5,
                    "Only one payment and no duplicate refund");
        }
        h.succeed();
    }

    @GameTest public void surveyPickupDoesNotProtectAnIdenticalCursorReplacement(GameTestHelper h) {
        var player = h.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        var menu = table(h, player);
        player.containerMenu = menu;
        menu.getSlot(0).set(chart(h.getLevel(), 256, -256, Ore.GOLD));
        menu.getSlot(1).set(new ItemStack(Items.MAP, 3));
        menu.clicked(2, 0, ContainerInput.QUICK_MOVE, player);
        menu.clicked(1, 0, ContainerInput.PICKUP, player);
        var paid = menu.getCarried().copy();
        h.assertTrue(paid.getCount() == 2 && FieldTransfers.active(menu), "Paid change on cursor");
        player.getInventory().setItem(3, paid.copy());
        menu.clicked(32, 0, ContainerInput.PICKUP, player);
        menu.clicked(33, 0, ContainerInput.PICKUP, player);
        h.assertTrue(ItemStack.matches(paid, player.getInventory().getItem(2))
                && ItemStack.matches(paid, menu.getCarried()) && !FieldTransfers.active(menu),
                "Ordinary blanks on the cursor keep vanilla handling");
        player.closeContainer();
        h.succeed();
    }

    @GameTest public void bulkMapCopiesRequireRoomForEachPair(GameTestHelper h) {
        var player=h.makeMockServerPlayerInLevel();
        var menu=table(h,player);
        var inv=player.getInventory();
        var map=chart(h.getLevel(),256,-256,Ore.COPPER);
        map.set(DataComponents.CUSTOM_NAME,Component.literal("Copper ridge"));
        int max=map.getMaxStackSize();
        for(int i=0;i<36;i++)inv.setItem(i,new ItemStack(Items.STONE,64));
        inv.setItem(0,map.copyWithCount(max-3));
        var other=map.copyWithCount(max-2);
        other.set(DataComponents.CUSTOM_NAME,Component.literal("Other copy"));
        inv.setItem(1,other);
        menu.getSlot(0).set(map.copyWithCount(2));
        menu.getSlot(1).set(new ItemStack(Items.MAP,2));

        menu.clicked(2,0,net.minecraft.world.inventory.ContainerInput.QUICK_MOVE,player);
        h.assertTrue(ItemStack.matches(inv.getItem(0),map.copyWithCount(max-1))&&inv.getItem(1).getCount()==max-2,
                "only one complete pair fits, differently named copies do not merge");
        h.assertTrue(ItemStack.matches(menu.getSlot(0).getItem(),map)&&menu.getSlot(1).getItem().getCount()==1
                &&ItemStack.matches(menu.getSlot(2).getItem(),map.copyWithCount(2)),"keep inputs and preview");
        h.assertTrue(menu.quickMoveStack(player,2).isEmpty(),"one space still cannot take two");
        inv.setItem(9,map.copyWithCount(max-1));
        menu.clicked(2,0,net.minecraft.world.inventory.ContainerInput.QUICK_MOVE,player);
        h.assertTrue(ItemStack.matches(inv.getItem(0),map.copyWithCount(max))
                &&ItemStack.matches(inv.getItem(9),map.copyWithCount(max)),"one space in each of two stacks");
        h.assertTrue(!menu.getSlot(0).hasItem()&&!menu.getSlot(1).hasItem()&&!menu.getSlot(2).hasItem(),
                "second pair spends the remaining inputs once");
        h.succeed();
    }
}
