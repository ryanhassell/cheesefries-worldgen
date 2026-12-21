package org.realisticworldgen.fabric;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.GoldPanning.Kind;
import static org.realisticworldgen.fabric.GoldPanning.washDiamond;

class DiamondPanTests {
    @BeforeAll static void setup() {
        ProspectorTests.setup();
        for(var item:List.of(Items.FLINT,Items.DIAMOND)) {
            var holder=item.builtInRegistryHolder();
            if(!holder.areComponentsBound()) holder.bindComponents(DataComponents.COMMON_ITEM_COMPONENTS);
        }
    }

    @Test void losingPermissionDuringTheSwirlCancelsEitherBedBeforeConsumption() {
        for(var kind:List.of(Kind.GILDED,Kind.DIAMOND_GRAVEL)) {
            class Attempt {
                boolean spectator=false,build=true,interact=true;
                int consumed;
                GoldPanning.Result finish() {
                    return GoldPanning.finishOneShot(spectator,build,()->interact,()->{
                        consumed++;
                        return new GoldPanning.Result(kind,new ItemStack(Items.FLINT),null);
                    });
                }
            }
            for(int change=0;change<3;change++) {
                var attempt=new Attempt();
                // All three checks passed at the start. Revoke just one before the final tick.
                if(change==0) attempt.spectator=true;
                if(change==1) attempt.build=false;
                if(change==2) attempt.interact=false;
                var denied=attempt.finish();
                assertEquals(Kind.NONE,denied.kind()); // finishUsingItem charges wear only for non-NONE
                assertFalse(denied.found());
                assertEquals(0,attempt.consumed);
            }
            var allowed=new Attempt();
            assertEquals(kind,allowed.finish().kind());
            assertEquals(1,allowed.consumed);
        }
    }

    @Test void theSavedSeedGetsOneDrawAndOnlyTheFirstStackEvenWithTwoFinishers() {
        var bed=new AtomicBoolean(true);
        var rolls=new AtomicInteger();
        long seed=-7887102399441007L;
        for(int player=0;player<2;player++) {
            var result=washDiamond(ItemStack.EMPTY,PlacerLoot.DIAMOND,seed,()->bed.compareAndSet(true,false),s->{
                assertFalse(bed.get());
                assertEquals(seed,s);
                rolls.incrementAndGet();
                return List.of(new ItemStack(Items.FLINT),new ItemStack(Items.DIAMOND));
            });
            assertEquals(player==0?Kind.DIAMOND_GRAVEL:Kind.NONE,result.kind());
            assertEquals(player==0,result.found());
            if(player==0) assertTrue(result.find().is(Items.FLINT));
            assertNull(result.pan());
        }
        assertEquals(1,rolls.get());
    }

    @Test void partiallyBrushedFindSurvivesRemovalAndIsNeverRerolled() {
        var held=new ItemStack(Items.DIAMOND);
        held.set(DataComponents.CUSTOM_NAME,Component.literal("Revealed find"));
        var before=held.copy();
        var result=washDiamond(held,null,23,()->{
            held.shrink(1);
            return true;
        },s->fail("already brushed"));
        assertEquals(Kind.DIAMOND_GRAVEL,result.kind());
        assertTrue(ItemStack.matches(before,result.find()));
        assertTrue(held.isEmpty());
        var failed=washDiamond(before,null,23,()->false,s->fail("failed replacement"));
        assertEquals(Kind.NONE,failed.kind());
        assertFalse(failed.found());
    }

    @Test void noFallbackForUnseededForeignOrConflictingSources() {
        var none=ItemStack.EMPTY;
        var held=new ItemStack(Items.FLINT);
        for(var result:List.of(
                washDiamond(none,null,31,()->fail("no source"),s->fail("no default")),
                washDiamond(none,PlacerLoot.POCKET,31,()->fail("gold table"),s->fail("foreign roll")),
                washDiamond(held,PlacerLoot.DIAMOND,31,()->fail("both sources"),s->fail("conflict")))) {
            assertEquals(Kind.NONE,result.kind());
            assertFalse(result.found());
        }
        assertEquals(1,held.getCount());
    }

    @Test void aValidEmptyTableResultStillExhaustsTheOneShotBed() {
        var rolls=new AtomicInteger();
        var result=washDiamond(ItemStack.EMPTY,PlacerLoot.DIAMOND,17,()->true,s->{
            rolls.incrementAndGet();
            return List.of();
        });
        assertEquals(1,rolls.get());
        assertEquals(Kind.DIAMOND_GRAVEL,result.kind());
        assertFalse(result.found());
    }
}
