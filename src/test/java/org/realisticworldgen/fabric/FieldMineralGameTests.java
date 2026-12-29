package org.realisticworldgen.fabric;

import java.util.List;
import org.realisticworldgen.fabric.bird.NestSites;
import org.realisticworldgen.fabric.mob.MobSpawns;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.SmithingMenu;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.equipment.trim.ArmorTrim;
import net.minecraft.world.item.equipment.trim.TrimPatterns;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Loaded-registry checks for a disposable Fabric GameTest world. No changes outside the test volume. */
public final class FieldMineralGameTests {
    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);
    }

    private static void check(GameTestHelper test,BlockPos at,Block block,Item expected,boolean stone) {
        var state=block.defaultBlockState();
        var level=test.getLevel();
        level.setBlockAndUpdate(at,state);
        var wall=new NestSites.LevelTerrain(level);
        test.assertTrue(MobSpawns.wallStone(state)&&wall.stone(at)&&wall.solid(at),"Cliff gap at "+block);
        test.assertTrue(!MobSpawns.rockBlock(state)&&!state.is(net.minecraft.tags.BlockTags.STONE_ORE_REPLACEABLES),
                "Mineral face treated as seabed or replaceable stone");
        test.assertTrue(state.requiresCorrectToolForDrops(),"Block must require a tool");
        for(var tool:List.of(Items.WOODEN_PICKAXE,Items.GOLDEN_PICKAXE,Items.DIAMOND_SHOVEL,Items.IRON_AXE)) {
            test.assertTrue(!new ItemStack(tool).isCorrectToolForDrops(state),"Unexpected tool "+tool);
        }
        for(var tool:List.of(Items.STONE_PICKAXE,Items.COPPER_PICKAXE,BronzeContent.PICKAXE)) {
            test.assertTrue(new ItemStack(tool).isCorrectToolForDrops(state)==stone,"Wrong stone/copper/bronze threshold");
        }
        var pick=new ItemStack(Items.IRON_PICKAXE);
        test.assertTrue(pick.isCorrectToolForDrops(state),"Iron pickaxe should work");
        var drops=Block.getDrops(state,level,at,null,null,pick);
        test.assertTrue(drops.size()==1&&drops.getFirst().is(expected)&&drops.getFirst().getCount()==1,"Wrong sample");
        var enchantments=level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        var silk=pick.copy();
        silk.enchant(enchantments.getOrThrow(Enchantments.SILK_TOUCH),1);
        var silkDrops=Block.getDrops(state,level,at,null,null,silk);
        test.assertTrue(silkDrops.size()==1&&silkDrops.getFirst().is(expected)&&silkDrops.getFirst().getCount()==1,
                "Silk Touch must yield one sample");
        var fortune=pick.copy();
        fortune.enchant(enchantments.getOrThrow(Enchantments.FORTUNE),3);
        var bonus=Block.getDrops(state,level,at,null,null,fortune);
        test.assertTrue(bonus.size()==1&&bonus.getFirst().is(expected)&&bonus.getFirst().getCount()>=1
                &&bonus.getFirst().getCount()<=4,"Unexpected Fortune III drop");
        for(boolean data:new boolean[]{false,true}) {
            var clone=state.getCloneItemStack(level,at,data);
            test.assertTrue(clone.is(expected)&&clone.getCount()==1,"Pick-block differs from the drop");
        }
        var key=BuiltInRegistries.BLOCK.getKey(block);
        test.assertTrue(!BuiltInRegistries.ITEM.containsKey(key)&&block.asItem()==Items.AIR,"Placeable ore "+key);
    }

    @GameTest public void oresAndBuildingStones(GameTestHelper test) {
        var at=test.absolutePos(new BlockPos(3,2,3));
        check(test,at,FieldMinerals.GABBRO_NICKEL_ORE,FieldMinerals.PENTLANDITE,false);
        check(test,at,FieldMinerals.ANORTHOSITE_TITANIUM_ORE,FieldMinerals.ILMENITE,false);
        check(test,at,FieldMinerals.PHOSPHORITE_APATITE_ORE,FieldMinerals.APATITE,true);
        check(test,at,FieldMinerals.SKARN_TUNGSTEN_ORE,FieldMinerals.SCHEELITE,false);
        var stone=java.util.Set.of("graphite","kyanite","barite","celestine","rhodochrosite","pyrolusite","magnesite");
        for(var name:AdditionalMinerals.ids()) {
            var face=AdditionalMinerals.ore(name);
            var sample=AdditionalMinerals.sample(name);
            var key=id(AdditionalMinerals.host(name)+"_"+name+"_ore");
            test.assertTrue(BuiltInRegistries.BLOCK.getKey(face).equals(key),"Wrong face ID for "+name);
            test.assertTrue(BuiltInRegistries.ITEM.getKey(sample).equals(id(name)),"Wrong sample ID for "+name);
            check(test,at,face,sample,stone.contains(name));
        }
        for(var other:List.of(Blocks.STONE_BRICKS,Blocks.POLISHED_DIORITE,Blocks.IRON_ORE)) {
            test.getLevel().setBlockAndUpdate(at,other.defaultBlockState());
            test.assertTrue(!MobSpawns.wallStone(other.defaultBlockState())&&!new NestSites.LevelTerrain(test.getLevel()).stone(at),
                    "Extended natural cliff rules to "+other);
        }
        for(var rock:List.of(FieldMinerals.GABBRO,FieldMinerals.ANORTHOSITE,FieldMinerals.PHOSPHORITE,
                AdditionalMinerals.rock("mica_schist"),AdditionalMinerals.rock("dolostone"),
                AdditionalMinerals.rock("dunite"),AdditionalMinerals.rock("rhyolite"),
                AdditionalMinerals.rock("granitic_pegmatite"))) {
            var item=rock.asItem();
            test.assertTrue(item instanceof BlockItem b&&b.getBlock()==rock,"Broken block item");
            test.assertTrue(BuiltInRegistries.ITEM.getKey(item).equals(BuiltInRegistries.BLOCK.getKey(rock)),"Host ID");
            var pick=new ItemStack(Items.WOODEN_PICKAXE);
            var state=rock.defaultBlockState();
            test.assertTrue(state.requiresCorrectToolForDrops()&&pick.isCorrectToolForDrops(state),"Host pickaxe");
            test.getLevel().setBlockAndUpdate(at,state);
            var drops=Block.getDrops(state,test.getLevel(),at,null,null,pick);
            test.assertTrue(drops.size()==1&&drops.getFirst().is(item)&&drops.getFirst().getCount()==1,"Host self-drop");
        }
        test.assertTrue(BuiltInRegistries.ITEM.getValue(id("nickel_ingot"))==FieldMinerals.NICKEL_INGOT,"Nickel ID");
        test.succeed();
    }

    @GameTest public void apatiteFeedsWheatAndOtherMineralsDoNot(GameTestHelper test) {
        var level=test.getLevel();
        var pos=test.absolutePos(new BlockPos(3,2,3));
        level.setBlockAndUpdate(pos.below(),Blocks.FARMLAND.defaultBlockState());
        level.setBlockAndUpdate(pos,Blocks.WHEAT.defaultBlockState());
        var player=test.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        player.snapTo(Vec3.atBottomCenterOf(pos.east()));
        var hit=new BlockHitResult(Vec3.atCenterOf(pos),Direction.UP,pos,false);
        for(var item:List.of(FieldMinerals.PENTLANDITE,FieldMinerals.ILMENITE,FieldMinerals.SCHEELITE,
                FieldMinerals.NICKEL_INGOT,FieldMinerals.APATITE)) {
            var stack=new ItemStack(item,2);
            player.setItemInHand(InteractionHand.MAIN_HAND,stack);
            stack.useOn(new UseOnContext(player,InteractionHand.MAIN_HAND,hit));
            boolean fertilizer=item==FieldMinerals.APATITE;
            var state=level.getBlockState(pos);
            test.assertTrue(state.is(Blocks.WHEAT)&&(state.getValue(CropBlock.AGE)>0)==fertilizer,"Wrong crop response");
            test.assertTrue(stack.getCount()==(fertilizer?1:2),"Wrong fertilizer consumption");
            test.assertTrue(SampleKnowledge.known(player).equals(fertilizer ? java.util.Set.of("apatite") : java.util.Set.of()),
                    "Only successful fertilization should identify apatite");
        }
        test.succeed();
    }

    private static SmithingMenu smith(GameTestHelper test, ServerPlayer player, BlockPos pos) {
        var level = test.getLevel();
        test.assertTrue(player.openMenu(level.getBlockState(pos).getMenuProvider(level, pos)).isPresent(), "Open smithing table");
        test.assertTrue(player.containerMenu instanceof SmithingMenu, "Expected the vanilla smithing menu");
        var menu = (SmithingMenu) player.containerMenu;
        test.assertTrue(menu.stillValid(player) && menu.getCarried().isEmpty()
                && !menu.getSlot(SmithingMenu.RESULT_SLOT).hasItem(), "Stale preview on open");
        return menu;
    }

    private static void insert(GameTestHelper test, ServerPlayer player, SmithingMenu menu, int slot, ItemStack stack) {
        test.assertTrue(menu.getCarried().isEmpty() && !menu.getSlot(slot).hasItem(), "Expected empty slot " + slot);
        menu.setCarried(stack.copy());
        menu.clicked(slot, 0, ContainerInput.PICKUP, player);
        test.assertTrue(menu.getCarried().isEmpty() && ItemStack.matches(stack, menu.getSlot(slot).getItem()),
                "Rejected input " + stack);
    }

    private static void checkInventory(GameTestHelper test, ServerPlayer player, String phase, ItemStack... expected) {
        test.assertTrue(player.containerMenu == player.inventoryMenu, phase + " menu still open");
        var inventory = player.getInventory();
        int occupied = 0;
        for (int i = 0; i < inventory.getContainerSize(); i++) if (!inventory.getItem(i).isEmpty()) occupied++;
        test.assertTrue(occupied == expected.length, phase + " unexpected inventory stack count " + occupied);
        for (var stack : expected) {
            test.assertTrue(inventory.getNonEquipmentItems().stream().anyMatch(s -> ItemStack.matches(stack, s)),
                    phase + " missing exact stack " + stack);
        }
    }

    private static void checkTrim(GameTestHelper test, ServerPlayer player, BlockPos pos, Item item, String name) {
        var access = test.getLevel().registryAccess();
        var coast = access.lookupOrThrow(Registries.TRIM_PATTERN).getOrThrow(TrimPatterns.COAST);
        var key = ResourceKey.create(Registries.TRIM_MATERIAL, id(name));
        var material = access.lookupOrThrow(Registries.TRIM_MATERIAL).getOrThrow(key);
        var additive = new ItemStack(item, 2);
        String family = SampleCatalog.key(additive);
        test.assertTrue(additive.is(ItemTags.TRIM_MATERIALS)
                && material.equals(additive.get(DataComponents.PROVIDES_TRIM_MATERIAL)), name + " tag or key");
        var template = new ItemStack(Items.COAST_ARMOR_TRIM_SMITHING_TEMPLATE, 2);
        var helmet = new ItemStack(Items.IRON_HELMET);
        helmet.setDamageValue(19);
        helmet.set(DataComponents.CUSTOM_NAME, Component.literal("Survey " + name));
        helmet.enchant(access.lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.UNBREAKING), 2);
        var expected = helmet.copy();
        expected.set(DataComponents.TRIM, new ArmorTrim(material, coast));

        for (boolean cancel : new boolean[]{true, false}) {
            player.getInventory().clearContent();
            var menu = smith(test, player, pos);
            insert(test, player, menu, SmithingMenu.TEMPLATE_SLOT, template);
            insert(test, player, menu, SmithingMenu.BASE_SLOT, helmet);
            var result = menu.getSlot(SmithingMenu.RESULT_SLOT);
            test.assertTrue(!result.hasItem(), name + " preview without additive");
            if (cancel && item == FieldMinerals.NICKEL_INGOT) {
                for (var rejected : List.of(FieldMinerals.PENTLANDITE, NewOreItems.CHROMIUM_NUGGET, Items.STICK)) {
                    var wrong = new ItemStack(rejected);
                    test.assertTrue(!wrong.is(ItemTags.TRIM_MATERIALS)
                            && !wrong.has(DataComponents.PROVIDES_TRIM_MATERIAL), "Unexpected trim " + rejected);
                    menu.setCarried(wrong.copy());
                    menu.clicked(SmithingMenu.ADDITIONAL_SLOT, 0, ContainerInput.PICKUP, player);
                    test.assertTrue(ItemStack.matches(menu.getCarried(), wrong) && !result.hasItem()
                            && !menu.getSlot(SmithingMenu.ADDITIONAL_SLOT).hasItem(), "Accepted " + rejected);
                    menu.setCarried(ItemStack.EMPTY);
                }
            }
            insert(test, player, menu, SmithingMenu.ADDITIONAL_SLOT, additive);
            test.assertTrue(ItemStack.matches(expected, result.getItem()), name + " wrong preview");
            test.assertTrue(family == null || !SampleKnowledge.known(player).contains(family), name + " identified by preview");
            if (cancel) {
                player.closeContainer();
                checkInventory(test, player, name + " cancelled", template, helmet, additive);
                test.assertTrue(family == null || !SampleKnowledge.known(player).contains(family), name + " identified by cancel");
                continue;
            }
            menu.clicked(SmithingMenu.RESULT_SLOT, 0, ContainerInput.PICKUP, player);
            test.assertTrue(ItemStack.matches(expected, menu.getCarried()) && !result.hasItem()
                    && !menu.getSlot(SmithingMenu.BASE_SLOT).hasItem(), name + " changed helmet or extra result");
            test.assertTrue(family == null || SampleKnowledge.known(player).contains(family), name + " missed discovery");
            var spare = template.copyWithCount(1);
            var remainder = additive.copyWithCount(1);
            test.assertTrue(ItemStack.matches(spare, menu.getSlot(SmithingMenu.TEMPLATE_SLOT).getItem())
                    && ItemStack.matches(remainder, menu.getSlot(SmithingMenu.ADDITIONAL_SLOT).getItem()), name + " cost");
            menu.clicked(SmithingMenu.BASE_SLOT, 0, ContainerInput.PICKUP, player);
            test.assertTrue(menu.getCarried().isEmpty() && ItemStack.matches(expected, menu.getSlot(SmithingMenu.BASE_SLOT).getItem())
                    && !result.hasItem(), name + " duplicate trim");
            menu.clicked(SmithingMenu.RESULT_SLOT, 0, ContainerInput.PICKUP, player);
            player.closeContainer();
            checkInventory(test, player, name + " after duplicate", spare, expected, remainder);
        }
    }

    @GameTest public void interruptedFieldTrimReturnsOnlyTheInputsOnLogout(GameTestHelper test) {
        interruptedTrim(test, false);
    }

    @GameTest public void paidFieldTrimFollowsDeathLootBeforeTableRemoval(GameTestHelper test) {
        interruptedTrim(test, true);
    }

    private static void interruptedTrim(GameTestHelper test, boolean take) {
        var pos = test.absolutePos(new BlockPos(3, 2, 3));
        var level = test.getLevel();
        level.setBlockAndUpdate(pos, Blocks.SMITHING_TABLE.defaultBlockState());
        var player = test.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        player.snapTo(Vec3.atBottomCenterOf(pos.above()));
        var menu = smith(test, player, pos);
        var template = new ItemStack(Items.COAST_ARMOR_TRIM_SMITHING_TEMPLATE);
        var helmet = new ItemStack(Items.IRON_HELMET);
        helmet.setDamageValue(19);
        helmet.set(DataComponents.CUSTOM_NAME, Component.literal("Ridge"));
        var additive = new ItemStack(take ? NewOreItems.RUBY : NewOreItems.CHROMIUM_INGOT);
        insert(test, player, menu, SmithingMenu.TEMPLATE_SLOT, template);
        insert(test, player, menu, SmithingMenu.BASE_SLOT, helmet);
        insert(test, player, menu, SmithingMenu.ADDITIONAL_SLOT, new ItemStack(Items.GOLD_INGOT));
        test.assertTrue(menu.getSlot(SmithingMenu.RESULT_SLOT).hasItem() && !FieldTransfers.active(menu),
                "Ordinary gold trim stays vanilla");
        menu.clicked(SmithingMenu.ADDITIONAL_SLOT, 0, ContainerInput.PICKUP, player);
        test.assertTrue(menu.getCarried().is(Items.GOLD_INGOT), "Remove the control material");
        menu.setCarried(ItemStack.EMPTY);
        insert(test, player, menu, SmithingMenu.ADDITIONAL_SLOT, additive);
        var result = menu.getSlot(SmithingMenu.RESULT_SLOT).getItem().copy();
        var trim = result.get(DataComponents.TRIM);
        test.assertTrue(trim != null && trim.material().equals(additive.get(DataComponents.PROVIDES_TRIM_MATERIAL)),
                "Expected a field trim preview");
        if (!take) {
            player.disconnect();
            menu.removed(player);
            checkInventory(test, player, "unpaid preview on logout", template, helmet, additive);
        } else {
            menu.clicked(SmithingMenu.RESULT_SLOT, 0, ContainerInput.PICKUP, player);
            test.assertTrue(ItemStack.matches(result, menu.getCarried()) && menu.getSlot(SmithingMenu.ADDITIONAL_SLOT).getItem().isEmpty(),
                    "Only the paid helmet is on the cursor");
            boolean keep = level.getGameRules().get(net.minecraft.world.level.gamerules.GameRules.KEEP_INVENTORY);
            player.setHealth(0);
            player.die(player.damageSources().generic());
            test.assertTrue(player.containerMenu == player.inventoryMenu && menu.getCarried().isEmpty(),
                    "Return the helmet before death loot");
            level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
            menu.removed(player);
            var drops = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                    player.getBoundingBox().inflate(3)).stream().map(net.minecraft.world.entity.item.ItemEntity::getItem)
                    .filter(stack -> ItemStack.matches(stack, result)).count();
            test.assertTrue(drops == (keep ? 0 : 1), "Drop the exact paid helmet once unless kept");
            checkInventory(test, player, "paid field trim", keep ? new ItemStack[]{result} : new ItemStack[0]);
        }
        test.succeed();
    }

    @GameTest public void mineralSmithingCostsAndCancellation(GameTestHelper test) {
        var pos = test.absolutePos(new BlockPos(3, 2, 3));
        test.getLevel().setBlockAndUpdate(pos, Blocks.SMITHING_TABLE.defaultBlockState());
        // A connected GameTest player exercises the real server-side return of inputs on close.
        var player = test.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        player.snapTo(Vec3.atBottomCenterOf(pos.above()));
        checkTrim(test, player, pos, FieldMinerals.NICKEL_INGOT, "nickel");
        checkTrim(test, player, pos, FieldMinerals.ILMENITE, "ilmenite");
        checkTrim(test, player, pos, FieldMinerals.APATITE, "apatite");
        checkTrim(test, player, pos, FieldMinerals.SCHEELITE, "scheelite");
        checkTrim(test, player, pos, NewOreItems.CHROMIUM_INGOT, "chromium");
        for (var name : List.of("kyanite", "rhodochrosite", "topaz", "tourmaline")) {
            test.assertTrue(name.equals(SampleCatalog.key(new ItemStack(AdditionalMinerals.sample(name)))), "Unknown " + name);
            checkTrim(test, player, pos, AdditionalMinerals.sample(name), name);
        }
        test.assertTrue("ruby".equals(SampleCatalog.key(new ItemStack(NewOreItems.RUBY))), "Unknown ruby");
        checkTrim(test, player, pos, NewOreItems.RUBY, "ruby");
        test.assertTrue("sapphire".equals(SampleCatalog.key(new ItemStack(NewOreItems.SAPPHIRE))), "Unknown sapphire");
        checkTrim(test, player, pos, NewOreItems.SAPPHIRE, "sapphire");
        test.assertTrue("jade".equals(SampleCatalog.key(new ItemStack(NewOreItems.JADE))), "Unknown jade");
        checkTrim(test, player, pos, NewOreItems.JADE, "jade");
        test.assertTrue("opal".equals(SampleCatalog.key(new ItemStack(NewOreItems.OPAL))), "Unknown opal");
        checkTrim(test, player, pos, NewOreItems.OPAL, "opal");
        var fluorite = new ItemStack(NewOreItems.FLUORITE);
        test.assertTrue("fluorite".equals(SampleCatalog.key(fluorite)) && FluxBlastFurnaceMenu.isFlux(fluorite),
                "Fluorite must remain a specimen and a flux");
        checkTrim(test, player, pos, NewOreItems.FLUORITE, "fluorite");
        player.getInventory().clearContent();
        System.out.println("QA_FIELD_SMITHING_PASS nickel ilmenite apatite scheelite chromium kyanite rhodochrosite topaz tourmaline ruby sapphire jade opal fluorite");
        test.succeed();
    }
}
