package org.realisticworldgen.fabric;

import java.util.HashSet;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.fabric.api.tag.convention.v2.ConventionalBlockTags;
import net.fabricmc.fabric.api.tag.convention.v2.ConventionalItemTags;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.planet.FluxSlots;

public final class WorkshopGameTests {
    @GameTest public void recipesAndCuts(GameTestHelper h) {
        var level=h.getLevel();
        var iron=new ItemStack(Items.IRON_INGOT);
        var log=new ItemStack(Items.SPRUCE_LOG);
        var plank=new ItemStack(Items.BIRCH_PLANKS);
        var brick=new ItemStack(Items.BRICK);
        var empty=ItemStack.EMPTY;
        var bench=CraftingInput.of(3,3,List.of(empty,iron,empty,plank,plank,plank,log,empty,log));
        var kiln=CraftingInput.of(3,2,List.of(brick,brick,brick,brick,new ItemStack(Items.FURNACE),brick));
        h.assertTrue(craft(level,bench).is(Workshop.CUTTER.asItem()),"woodcutter recipe");
        h.assertTrue(craft(level,kiln).is(Workshop.KILN.asItem()),"kiln recipe");
        var shapes=new HashSet<>();
        int inputs=0;
        for(var item:BuiltInRegistries.ITEM) {
            var cuts=Workshop.cuts(new ItemStack(item));
            if(cuts.isEmpty())continue;
            inputs++;
            h.assertTrue(cuts.size()==6,"all six options");
            for(var cut:cuts) {
                h.assertTrue(!cut.stack().isEmpty()&&cut.stack().getCount()==cut.amount(),"registered result");
                shapes.add(cut.block());
            }
        }
        h.assertTrue(inputs==26&&shapes.size()==84,"all 14 wood families and bark blocks");
        h.assertTrue(Workshop.cuts(log).equals(Workshop.cuts(new ItemStack(Items.SPRUCE_WOOD))),"bark wood");
        h.assertTrue(Workshop.cuts(plank).isEmpty(),"no planks");
        h.succeed();
    }

    @GameTest public void logFencesAndGatesUseCommonWoodenTags(GameTestHelper h) {
        var seen=new HashSet<>();
        for(var item:BuiltInRegistries.ITEM)for(var cut:Workshop.cuts(new ItemStack(item))) {
            boolean gate=cut.block() instanceof FenceGateBlock;
            if(!gate&&!(cut.block() instanceof FenceBlock))continue;
            if(!seen.add(cut.block()))continue;
            var state=cut.block().defaultBlockState();
            var stack=cut.stack();
            h.assertTrue(state.is(gate?ConventionalBlockTags.WOODEN_FENCE_GATES:ConventionalBlockTags.WOODEN_FENCES)
                    &&state.is(gate?ConventionalBlockTags.FENCE_GATES:ConventionalBlockTags.FENCES),
                    "common block tags for "+cut.block());
            h.assertTrue(stack.is(gate?ConventionalItemTags.WOODEN_FENCE_GATES:ConventionalItemTags.WOODEN_FENCES)
                    &&stack.is(gate?ConventionalItemTags.FENCE_GATES:ConventionalItemTags.FENCES),
                    "common item tags for "+cut.block());
        }
        h.assertTrue(seen.size()==28,"fence and gate for each log family");
        h.succeed();
    }

    private static ItemStack craft(ServerLevel level,CraftingInput input) {
        return level.getServer().getRecipeManager().getRecipeFor(RecipeType.CRAFTING,input,level)
                .orElseThrow().value().assemble(input);
    }

    @GameTest public void woodcutterAcceptsDatePalmLogsInEitherLeg(GameTestHelper h) {
        var empty=ItemStack.EMPTY;
        var iron=new ItemStack(Items.IRON_INGOT);
        var plank=new ItemStack(Items.BIRCH_PLANKS);
        var logs=List.of(new ItemStack(Items.OAK_LOG),new ItemStack(OasisContent.DATE_PALM_LOG));
        for(var left:logs)for(var right:logs) {
            var input=CraftingInput.of(3,3,List.of(empty,iron,empty,plank,plank,plank,left,empty,right));
            h.assertTrue(craft(h.getLevel(),input).is(Workshop.CUTTER.asItem()),"woodcutter legs "+left+" and "+right);
        }
        h.succeed();
    }

    @GameTest public void bambooCanBuildTheWoodcutterBeforeItIsSawn(GameTestHelper h) {
        var empty=ItemStack.EMPTY;
        var iron=new ItemStack(Items.IRON_INGOT);
        var plank=new ItemStack(Items.BAMBOO_PLANKS);
        var whole=new ItemStack(Items.BAMBOO_BLOCK);
        var stripped=new ItemStack(Items.STRIPPED_BAMBOO_BLOCK);
        var legs=List.of(whole,stripped,new ItemStack(Items.OAK_LOG));
        for(var left:legs)for(var right:legs) {
            var input=CraftingInput.of(3,3,List.of(empty,iron,empty,plank,plank,plank,left,empty,right));
            h.assertTrue(ItemStack.matches(craft(h.getLevel(),input),new ItemStack(Workshop.CUTTER)),
                    "One woodcutter with legs "+left+" and "+right);
        }
        for(var invalid:List.of(new ItemStack(Items.BAMBOO),plank,empty)) {
            var input=CraftingInput.of(3,3,List.of(empty,iron,empty,plank,plank,plank,whole,empty,invalid));
            h.assertTrue(h.getLevel().getServer().getRecipeManager().getRecipeFor(RecipeType.CRAFTING,input,h.getLevel())
                    .filter(r->r.value().assemble(input).is(Workshop.CUTTER.asItem())).isEmpty(),"Invalid leg "+invalid);
        }
        h.assertTrue(Workshop.cuts(whole).size()==6&&Workshop.cuts(stripped).isEmpty(),"Only whole bamboo keeps its bark");
        h.succeed();
    }

    @GameTest public void woodcutterChargesOneLogAndKeepsUncutStock(GameTestHelper h) {
        var player=h.makeMockServerPlayerInLevel();
        var level=h.getLevel();
        var pos=h.absolutePos(new BlockPos(2,2,2));
        level.setBlockAndUpdate(pos,Workshop.CUTTER.defaultBlockState());
        player.snapTo(net.minecraft.world.phys.Vec3.atCenterOf(pos));
        var menu=new WoodcutterMenu(1,player.getInventory(),ContainerLevelAccess.create(level,pos));
        h.assertFalse(menu.clickMenuButton(player,0),"cannot cut air");
        menu.getSlot(0).set(new ItemStack(Items.OAK_LOG,3));
        h.assertFalse(menu.clickMenuButton(player,-1)||menu.clickMenuButton(player,6),"invalid cut");
        h.assertTrue(menu.clickMenuButton(player,0),"select fence");
        var fence=Workshop.cuts(new ItemStack(Items.OAK_LOG)).getFirst().block().asItem();
        var take=menu.quickMoveStack(player,1);
        h.assertTrue(take.is(fence)&&take.getCount()==3&&player.getInventory().countItem(fence)==3,"one batch");
        h.assertTrue(menu.getSlot(0).getItem().getCount()==2&&menu.getSlot(1).getItem().getCount()==3,
                "one log spent and same cut ready");
        menu.getSlot(0).set(new ItemStack(Items.BIRCH_LOG,2));
        h.assertTrue(menu.getSlot(1).getItem().isEmpty()&&menu.selected()==-1,"no stale oak result");
        menu.clickMenuButton(player,3);
        var slab=menu.getSlot(1).getItem().getItem();
        for(int i=0;i<36;i++)player.getInventory().setItem(i,new ItemStack(Items.STONE,64));
        player.getInventory().setItem(0,new ItemStack(slab,62));
        h.assertTrue(menu.quickMoveStack(player,1).isEmpty()&&menu.getSlot(0).getItem().getCount()==2
                &&player.getInventory().countItem(slab)==62,"reject partial transfer");
        player.getInventory().setItem(0,ItemStack.EMPTY);
        menu.removed(player);
        h.assertTrue(player.getInventory().countItem(Items.BIRCH_LOG)==2,"return unused logs only");
        h.succeed();
    }

    private static ServerPlayer openWorkshop(GameTestHelper h,BlockPos pos,Block block) {
        var level=h.getLevel();
        level.setBlockAndUpdate(pos.below(),Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos.west().below(),Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos,block.defaultBlockState());
        var player=h.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        player.snapTo(Vec3.atBottomCenterOf(pos.west()));
        player.getInventory().clearContent();
        var hit=new BlockHitResult(Vec3.atCenterOf(pos).add(-0.5,0,0),Direction.WEST,pos,false);
        player.gameMode.useItemOn(player,level,player.getMainHandItem(),InteractionHand.MAIN_HAND,hit);
        h.assertTrue(!player.hasInfiniteMaterials()&&player.containerMenu.stillValid(player),"working Survival menu");
        return player;
    }

    private static ItemStack stoneBundle(int room) {
        var contents=new BundleContents.Mutable();
        contents.tryInsert(new ItemStack(Items.STONE,64-room));
        var bundle=new ItemStack(Items.BUNDLE);
        bundle.set(DataComponents.BUNDLE_CONTENTS,contents.toImmutable());
        return bundle;
    }

    private static int packed(ItemStack bundle,Item item) {
        return bundle.get(DataComponents.BUNDLE_CONTENTS).itemCopies()
                .filter(stack->stack.is(item)).mapToInt(ItemStack::getCount).sum();
    }

    // Bundle clicks use Slot.safeTake rather than either menu's quickMoveStack.
    private static void takeWithBundle(GameTestHelper h,ServerPlayer player,int result,ItemStack batch) {
        var menu=player.containerMenu;
        var bag=player.getInventory();
        int size=batch.getCount();
        for(int i=0;i<Inventory.INVENTORY_SIZE;i++)if(i!=9)bag.setItem(i,new ItemStack(Items.STONE,64));
        var shortBundle=stoneBundle(size-1);
        bag.setItem(10,shortBundle.copy());
        bag.setItem(11,stoneBundle(size));
        int first=menu.findSlot(bag,10).orElseThrow();
        menu.clicked(first,0,ContainerInput.PICKUP,player);
        menu.clicked(result,0,ContainerInput.PICKUP,player);
        h.assertTrue(ItemStack.matches(shortBundle,menu.getCarried())&&ItemStack.matches(batch,menu.getSlot(result).getItem()),
                "one space short must leave the bundle and whole output unchanged");
        menu.clicked(first,0,ContainerInput.PICKUP,player);
        menu.clicked(menu.findSlot(bag,11).orElseThrow(),0,ContainerInput.PICKUP,player);
        menu.clicked(result,0,ContainerInput.PICKUP,player);
        menu.clicked(result,0,ContainerInput.PICKUP,player);
        h.assertTrue(packed(menu.getCarried(),batch.getItem())==size&&packed(menu.getCarried(),Items.STONE)==64-size,
                "an exact fit takes one batch even after another click");
        player.closeContainer();
        menu.removed(player);
        h.assertTrue(menu.getCarried().isEmpty()&&ItemStack.matches(shortBundle,bag.getItem(10))
                &&bag.countItem(Items.BUNDLE)==2&&bag.countItem(batch.getItem())==0
                &&bag.getNonEquipmentItems().stream().filter(s->s.is(Items.BUNDLE))
                        .mapToInt(s->packed(s,batch.getItem())).sum()==size,"close returns both bundles and no loose output");
    }

    @GameTest public void woodcutterBundlePaysForOnlyOneCompleteCut(GameTestHelper h) {
        var player=openWorkshop(h,h.absolutePos(new BlockPos(2,2,2)),Workshop.CUTTER);
        var menu=(WoodcutterMenu)player.containerMenu;
        var logs=new ItemStack(Items.OAK_WOOD,2);
        logs.set(DataComponents.CUSTOM_NAME,Component.literal("Marked stock"));
        menu.getSlot(0).set(logs.copy());
        h.assertTrue(menu.clickMenuButton(player,3),"choose slabs");
        takeWithBundle(h,player,1,Workshop.cuts(logs).get(3).stack());
        h.assertTrue(!menu.getSlot(0).hasItem()&&!menu.getSlot(1).hasItem()
                &&player.getInventory().countItem(Items.OAK_WOOD)==1
                &&player.getInventory().getNonEquipmentItems().stream().anyMatch(s->ItemStack.matches(s,logs.copyWithCount(1))),
                "return the uncut named block without the next preview");
        h.succeed();
    }

    @GameTest public void kilnBundleKeepsUnfiredStockInTheBlock(GameTestHelper h) {
        var pos=h.absolutePos(new BlockPos(2,2,2));
        var level=h.getLevel();
        var player=openWorkshop(h,pos,Workshop.KILN);
        var kiln=(Kiln)level.getBlockEntity(pos);
        kiln.setItem(0,new ItemStack(Items.SAND,4));
        kiln.setItem(1,new ItemStack(Items.COAL,2));
        for(int i=0;i<200;i++)AbstractFurnaceBlockEntity.serverTick(level,pos,level.getBlockState(pos),kiln);
        takeWithBundle(h,player,2,new ItemStack(Items.GLASS,2));
        h.assertTrue(kiln.getItem(2).isEmpty()&&ItemStack.matches(kiln.getItem(0),new ItemStack(Items.SAND,2))
                &&ItemStack.matches(kiln.getItem(1),new ItemStack(Items.COAL))
                &&player.getInventory().countItem(Items.SAND)==0&&player.getInventory().countItem(Items.COAL)==0,
                "only the finished glass leaves the kiln");
        h.succeed();
    }

    @GameTest public void woodcutterReturnsUncutLogsAndOnlyTheTakenBatchBeforeDisconnect(GameTestHelper h) {
        var player=openWorkshop(h,h.absolutePos(new BlockPos(2,2,2)),Workshop.CUTTER);
        var bag=player.getInventory();
        var menu=(WoodcutterMenu)player.containerMenu;
        var logs=new ItemStack(Items.OAK_LOG,17);
        logs.set(DataComponents.CUSTOM_NAME,Component.literal("Marked oak"));
        bag.setItem(9,logs.copy());
        menu.clicked(menu.findSlot(bag,9).orElseThrow(),0,ContainerInput.QUICK_MOVE,player);
        h.assertTrue(menu.clickMenuButton(player,0),"fence cut");
        var batch=Workshop.cuts(logs).getFirst().stack();
        menu.clicked(1,0,ContainerInput.PICKUP,player);
        h.assertTrue(ItemStack.matches(menu.getCarried(),batch)&&ItemStack.matches(menu.getSlot(1).getItem(),batch),
                "one batch held and a second preview");
        player.disconnect();
        h.assertTrue(player.hasDisconnected()&&player.containerMenu==player.inventoryMenu&&menu.getCarried().isEmpty()
                &&!menu.getSlot(0).hasItem()&&!menu.getSlot(1).hasItem(),"return before player save");
        menu.removed(player);
        h.assertTrue(bag.countItem(Items.OAK_LOG)==16&&bag.countItem(batch.getItem())==3
                &&bag.getNonEquipmentItems().stream().anyMatch(s->ItemStack.matches(s,logs.copyWithCount(16))),
                "keep the named stock and exactly one paid batch");
        h.succeed();
    }

    private static ItemStack chestLot(int count) {
        var stack=new ItemStack(Items.DIAMOND,count);
        stack.set(DataComponents.CUSTOM_NAME,Component.literal("Blue lot"));
        return stack;
    }

    private static ServerPlayer splitChestLot(GameTestHelper h,boolean full) {
        var player=openWorkshop(h,h.absolutePos(new BlockPos(2,2,2)),LeadContent.CHEST);
        var menu=(LeadLinedChestMenu)player.containerMenu;
        var bag=player.getInventory();
        if(full)for(int i=0;i<36;i++)bag.setItem(i,new ItemStack(Items.STONE,64));
        bag.setItem(0,chestLot(57));
        bag.setItem(9,chestLot(62));
        menu.getSlot(0).set(chestLot(17));
        menu.clicked(0,0,ContainerInput.PICKUP,player);
        // Left drag over an empty chest slot and a player stack with room for two.
        menu.clicked(-999,0,ContainerInput.QUICK_CRAFT,player);
        menu.clicked(1,1,ContainerInput.QUICK_CRAFT,player);
        menu.clicked(menu.findSlot(bag,9).orElseThrow(),1,ContainerInput.QUICK_CRAFT,player);
        menu.clicked(-999,2,ContainerInput.QUICK_CRAFT,player);
        h.assertTrue(!menu.getSlot(0).hasItem()&&ItemStack.matches(chestLot(8),menu.getSlot(1).getItem())
                &&ItemStack.matches(chestLot(64),bag.getItem(9))&&ItemStack.matches(chestLot(7),menu.getCarried()),
                "split left seven diamonds on the cursor");
        return player;
    }

    @GameTest public void leadChestRemainderMergesBeforeDisconnect(GameTestHelper h) {
        var player=splitChestLot(h,true);
        var menu=player.containerMenu;
        var bag=player.getInventory();
        player.disconnect();
        h.assertTrue(player.containerMenu==player.inventoryMenu&&menu.getCarried().isEmpty(),"closed before save");
        h.assertTrue(ItemStack.matches(chestLot(64),bag.getItem(0))&&bag.countItem(Items.DIAMOND)==128
                &&bag.countItem(Items.STONE)==34*64&&menu.getSlot(1).container.countItem(Items.DIAMOND)==8,
                "last seven fit the matching stack without moving the chest contents");
        h.succeed();
    }

    @GameTest public void leadChestRemainderFollowsDeathLoot(GameTestHelper h) {
        var player=splitChestLot(h,false);
        var menu=player.containerMenu;
        var level=h.getLevel();
        boolean keep=level.getGameRules().get(GameRules.KEEP_INVENTORY);
        player.setHealth(0);
        player.die(player.damageSources().generic());
        h.assertTrue(player.containerMenu==player.inventoryMenu&&menu.getCarried().isEmpty(),"close before death loot");
        var lot=chestLot(1);
        int spilled=level.getEntitiesOfClass(ItemEntity.class,player.getBoundingBox().inflate(2)).stream()
                .map(ItemEntity::getItem).filter(s->ItemStack.isSameItemSameComponents(s,lot)).mapToInt(ItemStack::getCount).sum();
        h.assertTrue(spilled==(keep?0:128)&&player.getInventory().countItem(Items.DIAMOND)==(keep?128:0),
                "cursor and bag follow the same death rule exactly once");
        h.assertTrue(menu.getSlot(1).container.countItem(Items.DIAMOND)==8
                &&ItemStack.matches(chestLot(8),menu.getSlot(1).getItem()),"deposited half stays in chest");
        h.succeed();
    }

    @GameTest public void fluxCursorSurvivesDeathAndFurnaceRemoval(GameTestHelper h) {
        var pos=h.absolutePos(new BlockPos(2,2,2));
        var level=h.getLevel();
        var player=openWorkshop(h,pos,Blocks.BLAST_FURNACE);
        var menu=(FluxBlastFurnaceMenu)player.containerMenu;
        var bag=player.getInventory();
        var stock=new ItemStack(NewOreItems.FLUORITE,13);
        stock.set(DataComponents.CUSTOM_NAME,Component.literal("Blue vein"));
        bag.setItem(9,stock.copy());
        menu.clicked(menu.findSlot(bag,9).orElseThrow(),0,ContainerInput.QUICK_MOVE,player);
        h.assertTrue(bag.getItem(9).isEmpty()&&ItemStack.matches(menu.getSlot(FluxSlots.MENU_FLUX).getItem(),stock),
                "shift-click into flux slot");
        for(int i=0;i<Inventory.INVENTORY_SIZE;i++)bag.setItem(i,new ItemStack(Items.STONE));
        bag.setItem(9,stock.copyWithCount(62));
        menu.clicked(FluxSlots.MENU_FLUX,1,ContainerInput.PICKUP,player);
        h.assertTrue(ItemStack.matches(menu.getCarried(),stock.copyWithCount(7)),"seven named fluorite on cursor");

        boolean keep=level.getGameRules().get(GameRules.KEEP_INVENTORY);
        player.setHealth(0);
        player.die(player.damageSources().generic());
        h.assertTrue(player.containerMenu==player.inventoryMenu&&menu.getCarried().isEmpty()
                &&ItemStack.matches(menu.getSlot(FluxSlots.MENU_FLUX).getItem(),stock.copyWithCount(6)),
                "return cursor before death loot, leave furnace stock alone");
        h.assertTrue(level.setBlockAndUpdate(pos,Blocks.AIR.defaultBlockState()),"remove the open furnace");
        int loose=level.getEntitiesOfClass(ItemEntity.class,player.getBoundingBox().inflate(3)).stream()
                .map(ItemEntity::getItem).filter(s->ItemStack.isSameItemSameComponents(s,stock))
                .mapToInt(ItemStack::getCount).sum();
        h.assertTrue(loose==(keep?11:75)&&bag.countItem(NewOreItems.FLUORITE)==(keep?64:0),
                "account for both the two-item merge and five-item overflow, plus six from the block");
        h.succeed();
    }

    @GameTest public void blastByproductMergesBeforeDisconnect(GameTestHelper h) {
        var pos=h.absolutePos(new BlockPos(2,2,2));
        var player=openWorkshop(h,pos,Blocks.BLAST_FURNACE);
        var menu=(FluxBlastFurnaceMenu)player.containerMenu;
        var furnace=(AbstractFurnaceBlockEntity)h.getLevel().getBlockEntity(pos);
        var bag=player.getInventory();
        for(int i=0;i<Inventory.INVENTORY_SIZE;i++)bag.setItem(i,new ItemStack(Items.STONE));
        var product=new ItemStack(NewOreItems.CHROMIUM_NUGGET,13);
        bag.setItem(9,product.copyWithCount(57));
        furnace.setItem(FluxSlots.BYPRODUCT,product.copy());
        menu.clicked(FluxSlots.MENU_BYPRODUCT,1,ContainerInput.PICKUP,player);
        h.assertTrue(ItemStack.matches(menu.getCarried(),product.copyWithCount(7)),"split the byproduct");
        player.disconnect();
        h.assertTrue(player.hasDisconnected()&&player.containerMenu==player.inventoryMenu&&menu.getCarried().isEmpty()
                &&ItemStack.matches(bag.getItem(9),product.copyWithCount(64)),"merge before the player save");
        menu.removed(player);
        h.assertTrue(ItemStack.matches(furnace.getItem(FluxSlots.BYPRODUCT),product.copyWithCount(6))
                &&bag.countItem(NewOreItems.CHROMIUM_NUGGET)==64,"second close cannot repeat the transfer");
        h.succeed();
    }

    @GameTest public void kilnKeepsFuelWhenStackedBucketSwapWouldVoidIt(GameTestHelper h) {
        var level=h.getLevel();
        var pos=h.absolutePos(new BlockPos(2,2,2));
        var player=openWorkshop(h,pos,Workshop.KILN);
        var menu=(KilnMenu)player.containerMenu;
        var kiln=(Kiln)level.getBlockEntity(pos);
        var reserve=new ItemStack(Items.COAL,64);
        reserve.set(DataComponents.CUSTOM_NAME,Component.literal("Kiln reserve"));
        kiln.setItem(1,reserve.copy());
        kiln.setItem(2,new ItemStack(Items.GLASS,64));
        var inv=player.getInventory();
        for(int i=0;i<Inventory.INVENTORY_SIZE;i++)inv.setItem(i,new ItemStack(Items.STONE,64));
        inv.setItem(0,new ItemStack(Items.BUCKET,16));
        inv.setItem(9,reserve.copyWithCount(63));
        player.setGameMode(GameType.CREATIVE);
        h.assertTrue(player.hasInfiniteMaterials()&&player.containerMenu==menu,"Creative access to stocked kiln");
        menu.clicked(30,0,ContainerInput.QUICK_MOVE,player);
        menu.clicked(2,0,ContainerInput.QUICK_MOVE,player);
        menu.clicked(1,0,ContainerInput.SWAP,player);
        h.assertTrue(ItemStack.matches(kiln.getItem(1),reserve)&&ItemStack.matches(inv.getItem(9),reserve.copyWithCount(63))
                &&ItemStack.matches(inv.getItem(0),new ItemStack(Items.BUCKET,16))&&kiln.getItem(2).getCount()==64,
                "One free coal space cannot take the whole reserve. Refuse the swap before splitting buckets");
        level.setBlockAndUpdate(pos,Blocks.AIR.defaultBlockState());
        h.assertTrue(menu.quickMoveStack(player,1).isEmpty()&&menu.quickMoveStack(player,2).isEmpty(),
                "Stale menu cannot claim dropped fuel or glass");
        player.closeContainer();
        var drops=level.getEntitiesOfClass(ItemEntity.class,player.getBoundingBox().inflate(3)).stream()
                .map(ItemEntity::getItem).toList();
        h.assertTrue(drops.stream().filter(s->ItemStack.isSameItemSameComponents(s,reserve)).mapToInt(ItemStack::getCount).sum()==64
                &&drops.stream().filter(s->s.is(Items.GLASS)).mapToInt(ItemStack::getCount).sum()==64
                &&inv.countItem(Items.COAL)==63&&inv.countItem(Items.BUCKET)==16,"Break returns both full slots once");
        h.succeed();
    }

    @GameTest public void kilnCanReturnFuelAcrossTwoPartialStacks(GameTestHelper h) {
        var pos=h.absolutePos(new BlockPos(2,2,2));
        var player=openWorkshop(h,pos,Workshop.KILN);
        var menu=(KilnMenu)player.containerMenu;
        var kiln=(Kiln)h.getLevel().getBlockEntity(pos);
        kiln.setItem(1,new ItemStack(Items.COAL,64));
        var inv=player.getInventory();
        for(int i=0;i<Inventory.INVENTORY_SIZE;i++)inv.setItem(i,new ItemStack(Items.STONE,64));
        inv.setItem(Inventory.SLOT_OFFHAND,new ItemStack(Items.BUCKET,2));
        inv.setItem(9,new ItemStack(Items.COAL,17));
        inv.setItem(10,new ItemStack(Items.COAL,47));
        player.setGameMode(GameType.CREATIVE);
        menu.clicked(1,Inventory.SLOT_OFFHAND,ContainerInput.SWAP,player);
        h.assertTrue(inv.countItem(Items.COAL)==128&&ItemStack.matches(inv.getItem(Inventory.SLOT_OFFHAND),new ItemStack(Items.BUCKET))
                &&ItemStack.matches(kiln.getItem(1),new ItemStack(Items.BUCKET)),"Full fuel return fits across two stacks");
        h.succeed();
    }

    @GameTest public void kilnCursorFollowsDeathRulesWithoutEmptyingTheKiln(GameTestHelper h) {
        var pos=h.absolutePos(new BlockPos(2,2,2));
        var level=h.getLevel();
        var player=openWorkshop(h,pos,Workshop.KILN);
        var menu=(KilnMenu)player.containerMenu;
        var kiln=(Kiln)level.getBlockEntity(pos);
        kiln.setItem(0,new ItemStack(Items.SAND,4));
        kiln.setItem(1,new ItemStack(Items.COAL,2));
        for(int i=0;i<200;i++)AbstractFurnaceBlockEntity.serverTick(level,pos,level.getBlockState(pos),kiln);
        menu.clicked(2,1,ContainerInput.PICKUP,player);
        h.assertTrue(ItemStack.matches(menu.getCarried(),new ItemStack(Items.GLASS)),"half of two fired glass");
        boolean keep=level.getGameRules().get(GameRules.KEEP_INVENTORY);
        player.setHealth(0);
        player.die(player.damageSources().generic());
        h.assertTrue(player.containerMenu==player.inventoryMenu&&menu.getCarried().isEmpty(),"close before death loot");
        int spilled=level.getEntitiesOfClass(ItemEntity.class,player.getBoundingBox().inflate(2)).stream()
                .map(ItemEntity::getItem).filter(s->s.is(Items.GLASS)).mapToInt(ItemStack::getCount).sum();
        h.assertTrue(spilled==(keep?0:1)&&player.getInventory().countItem(Items.GLASS)==(keep?1:0),"one cursor item");
        h.assertTrue(ItemStack.matches(kiln.getItem(0),new ItemStack(Items.SAND,2))
                &&ItemStack.matches(kiln.getItem(1),new ItemStack(Items.COAL))
                &&ItemStack.matches(kiln.getItem(2),new ItemStack(Items.GLASS)),"kiln contents stay put");
        h.succeed();
    }

    @GameTest public void kilnAcceptsLocalStoneAndIgnoresOreRecipes(GameTestHelper h) {
        var level=h.getLevel();
        var pos=h.absolutePos(new BlockPos(3,2,3));
        level.setBlockAndUpdate(pos,Workshop.KILN.defaultBlockState());
        var kiln=(Kiln)level.getBlockEntity(pos);
        var shale=BuiltInRegistries.ITEM.getOptional(Workshop.id("shale")).orElseThrow();
        var menu=kiln.createMenu(2,h.makeMockServerPlayerInLevel().getInventory());
        h.assertTrue(menu.getSlot(0).mayPlace(new ItemStack(shale))
                &&menu.getSlot(0).mayPlace(new ItemStack(Items.RESIN_CLUMP)),"shale and resin");
        h.assertFalse(menu.getSlot(0).mayPlace(new ItemStack(Items.REDSTONE_ORE)),"even ores in vanilla's blocks category");
        kiln.setItem(0,new ItemStack(shale));
        kiln.setItem(1,new ItemStack(Items.COAL));
        for(int i=0;i<100;i++)AbstractFurnaceBlockEntity.serverTick(level,pos,level.getBlockState(pos),kiln);
        h.assertTrue(kiln.getItem(2).is(Items.STONE),"shale fires into stone");
        h.succeed();
    }

    @GameTest public void kilnCountsOddFuelAcrossReload(GameTestHelper h) {
        var level=h.getLevel();
        var pos=h.absolutePos(new BlockPos(3,2,3));
        level.setBlockAndUpdate(pos,Workshop.KILN.defaultBlockState());
        var kiln=(Kiln)level.getBlockEntity(pos);
        var carpet=BuiltInRegistries.ITEM.getOptional(Identifier.withDefaultNamespace("white_carpet")).orElseThrow();
        var rock=BuiltInRegistries.ITEM.getOptional(Workshop.id("granitic_pegmatite")).orElseThrow();
        kiln.setItem(0,new ItemStack(rock,18));
        kiln.setItem(1,new ItemStack(carpet,50));
        for(int tick=1;tick<=1701;tick++) {
            AbstractFurnaceBlockEntity.serverTick(level,pos,level.getBlockState(pos),kiln);
            if(tick==20) {
                var saved=kiln.saveWithFullMetadata(level.registryAccess());
                var loaded=BlockEntity.loadStatic(pos,level.getBlockState(pos),saved,level.registryAccess());
                h.assertTrue(loaded instanceof Kiln,"Restore the burning kiln");
                kiln=(Kiln)loaded;
                level.setBlockEntity(kiln);
            }
            if(tick==67||tick==100) {
                h.assertTrue(kiln.getItem(1).getCount()==(tick==67?48:47),"Odd fuels keep their shared half tick");
                h.assertTrue(kiln.getItem(2).getCount()==(tick==67?0:1),"Three carpets still fire one stone");
            }
            if(tick==1675||tick==1676)h.assertTrue(level.getBlockState(pos).getValue(AbstractFurnaceBlock.LIT)==(tick==1675),
                    "Fifty carpets have 1675 kiln ticks");
        }
        h.assertTrue(kiln.getItem(1).isEmpty()&&ItemStack.matches(kiln.getItem(0),new ItemStack(rock,2))
                &&ItemStack.matches(kiln.getItem(2),new ItemStack(Items.STONE,16)),"The seventeenth stone needs more fuel");
        h.succeed();
    }

    @GameTest public void kilnFiresEightGlassPerCoalInEightHundredTicks(GameTestHelper h) {
        var pos=h.absolutePos(new BlockPos(2,2,2));
        var level=h.getLevel();
        level.setBlockAndUpdate(pos,Workshop.KILN.defaultBlockState());
        var kiln=(Kiln)level.getBlockEntity(pos);
        h.assertTrue(kiln.canPlaceItemThroughFace(0,new ItemStack(Items.SAND),Direction.UP)
                &&kiln.canPlaceItem(0,new ItemStack(Items.CLAY_BALL))
                &&!kiln.canPlaceItem(0,new ItemStack(OasisContent.DATE_PALM_LOG)),"building inputs");
        h.assertFalse(kiln.canPlaceItem(0,new ItemStack(Items.RAW_IRON))
                ||kiln.canPlaceItem(0,new ItemStack(Items.BEEF))||kiln.canPlaceItem(0,new ItemStack(Items.IRON_ORE)),
                "no meals or ores");
        kiln.setItem(0,new ItemStack(Items.SAND,9));
        kiln.setItem(1,new ItemStack(Items.COAL));
        for(int i=1;i<=801;i++) {
            AbstractFurnaceBlockEntity.serverTick(level,pos,level.getBlockState(pos),kiln);
            if(i==99)h.assertTrue(kiln.getItem(2).isEmpty()&&level.getBlockState(pos).getValue(AbstractFurnaceBlock.LIT),"heating");
            if(i==100)h.assertTrue(kiln.getItem(2).is(Items.GLASS),"glass at five seconds");
        }
        h.assertTrue(kiln.getItem(2).getCount()==8&&kiln.getItem(0).getCount()==1&&kiln.getItem(1).isEmpty()
                &&!level.getBlockState(pos).getValue(AbstractFurnaceBlock.LIT),"one coal, eight blocks, fire out");
        h.succeed();
    }
}
