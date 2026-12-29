package org.realisticworldgen.fabric;

import java.util.Set;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.fabric.LensCue.Tier;

public final class PeridotStudyGameTests {
    private static void check(GameTestHelper test, ServerPlayer reader, BlockPos at, Tier expected) {
        var hand = InteractionHand.MAIN_HAND;
        var lens = new ItemStack(GoldPanContent.HAND_LENS);
        var gem = new ItemStack(NewOreItems.PERIDOT);
        reader.setItemInHand(hand, lens);
        reader.setItemInHand(InteractionHand.OFF_HAND, gem);
        reader.snapTo(Vec3.atBottomCenterOf(at.north(2).below()), 0, 0);
        reader.setYHeadRot(0);
        var hit = LensCue.first(at, reader.pick(reader.blockInteractionRange(), 1, false));
        test.assertTrue(hit != null && hit.getDirection() == Direction.NORTH, "Need a visible wall");
        var before = lens.copy();
        var reference = gem.copy();
        var known = SampleKnowledge.known(reader);
        var context = new UseOnContext(reader, hand, hit);
        var timers = reader.getCooldowns();
        var accepted = lens.useOn(context).consumesAction();
        test.assertTrue(accepted == (expected != null) && timers.isOnCooldown(lens) == accepted, "Wrong reader");
        if (accepted) {
            test.assertTrue(PeridotStudy.inspect(reader, hit) == expected, "Wrong contact strength");
            test.assertTrue(lens.useOn(context) == InteractionResult.PASS, "Repeated during cooldown");
            timers.removeCooldown(timers.getCooldownGroup(lens));
        }
        test.assertTrue(ItemStack.matches(reference, reader.getOffhandItem())
                && ItemStack.matches(before, reader.getMainHandItem()) && SampleKnowledge.known(reader).equals(known),
                "Comparison must leave both stacks and personal knowledge unchanged");
    }

    @GameTest public void onlyTheReaderWhoTestedTheGemCanCompareTheExposedEdge(GameTestHelper test) {
        var level = test.getLevel();
        var at = test.absolutePos(new BlockPos(3, 2, 4));
        var reader = test.makeMockServerPlayerInLevel();
        var other = test.makeMockServerPlayerInLevel();
        reader.setGameMode(GameType.SURVIVAL);
        other.setGameMode(GameType.SURVIVAL);
        level.setBlockAndUpdate(at, Blocks.BASALT.defaultBlockState());
        level.setBlockAndUpdate(at.east(), PeridotContent.PERIDOT_ORE.defaultBlockState());
        check(test, reader, at, null);
        test.assertTrue(SampleKnowledge.learn(reader, "peridot"), "Fixture needs one tested family");
        check(test, reader, at, Tier.CLEAR);
        check(test, other, at, null);
        level.setBlockAndUpdate(at.east().north(), Blocks.STONE.defaultBlockState());
        check(test, reader, at, Tier.NEUTRAL);
        level.removeBlock(at.east().north(), false);
        level.setBlockAndUpdate(at.east(), OphioliteContent.PERIDOTITE.defaultBlockState());
        check(test, reader, at, Tier.TRACE);
        test.assertTrue(SampleKnowledge.known(other).isEmpty() && SampleKnowledge.known(reader).equals(Set.of("peridot")),
                "The demonstration wall must never teach the other player");
        test.succeed();
    }
}
