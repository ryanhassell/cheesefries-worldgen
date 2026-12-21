package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CoverLedgerRecoveryTests {
    private static final long WEST=BlockPos.asLong(-17,65,31), EAST=BlockPos.asLong(16,70,-3);

    private static <T> CompoundTag save(Codec<T> codec,T data) {
        return (CompoundTag)codec.encodeStart(NbtOps.INSTANCE,data).getOrThrow();
    }

    // SavedDataStorage reads resultOrPartial. Throwing here makes it treat the entire file as absent.
    private static <T> T recover(Codec<T> codec,CompoundTag tag) {
        var result=assertDoesNotThrow(()->codec.parse(NbtOps.INSTANCE,tag));
        assertTrue(result.error().isPresent());
        T partial=result.resultOrPartial(message->{}).orElseThrow();
        return codec.parse(NbtOps.INSTANCE,save(codec,partial)).getOrThrow();
    }

    private static RainPuddleSavedData water() {
        var data=new RainPuddleSavedData();
        data.set(WEST,8,0);
        data.set(EAST,1.25,57);
        return data;
    }

    private static IceSheetSavedData ice() {
        var data=new IceSheetSavedData();
        data.put(new IceSheetSavedData.Entry(WEST,8,Long.MAX_VALUE,-1,-1));
        data.put(new IceSheetSavedData.Entry(EAST,1,0,0,91));
        return data;
    }

    @Test void badPuddleDepthDoesNotRetireOtherPuddles() {
        var codec=RainPuddleSavedData.CODEC;
        var data=water();
        for(float depth:new float[]{0,-1,Math.nextUp(8f),Float.NaN,Float.POSITIVE_INFINITY}) {
            var tag=save(codec,data);
            tag.getListOrEmpty("puddles").getCompoundOrEmpty(0).putFloat("depth_mm",depth);
            assertEquals(Map.of(EAST,data.get(EAST)),recover(codec,tag).entries());
        }
    }

    @Test void negativeUpdateDoesNotDiscardOtherPuddles() {
        var data=water();
        var tag=save(RainPuddleSavedData.CODEC,data);
        tag.getListOrEmpty("puddles").getCompoundOrEmpty(1).putLong("last_update_game_tick",-1);
        assertEquals(Map.of(WEST,data.get(WEST)),recover(RainPuddleSavedData.CODEC,tag).entries());
    }

    @Test void badSheetCursorsPreserveUnrelatedIce() {
        var data=ice();
        for(String field:new String[]{"next_growth_tick","warm_since_tick","last_observed_tick"}) {
            var tag=save(IceSheetSavedData.CODEC,data);
            tag.getListOrEmpty("sheets").getCompoundOrEmpty(1).putLong(field,field.equals("next_growth_tick")?-1:-2);
            assertEquals(Map.of(WEST,data.get(WEST)),recover(IceSheetSavedData.CODEC,tag).entries());
        }
    }

    @Test void badDormantCursorPreservesActiveAndOtherDormantChunks() {
        var data=ice();
        data.releaseChunk(1,-1);
        data.put(new IceSheetSavedData.Entry(BlockPos.asLong(0,67,0),1,10,-1,0));
        data.releaseChunk(0,0);
        var tag=save(IceSheetSavedData.CODEC,data);
        tag.getListOrEmpty("dormant_chunks").getCompoundOrEmpty(0).putLong("last_observed_tick",-1);
        var loaded=recover(IceSheetSavedData.CODEC,tag);
        assertEquals(data.entries(),loaded.entries());
        assertTrue(loaded.dormantObserved(1,-1).isEmpty());
        assertEquals(0,loaded.dormantObserved(0,0).orElseThrow());
    }

    @Test void duplicateOwnersAndUnknownSchemasStillFailClosed() {
        var puddles=RainPuddleSavedData.CODEC;
        var sheets=IceSheetSavedData.CODEC;
        for(boolean duplicate:new boolean[]{true,false}) {
            var p=save(puddles,water());
            var s=save(sheets,ice());
            if(duplicate) {
                p.getListOrEmpty("puddles").getCompoundOrEmpty(0).putLong("position",EAST);
                s.getListOrEmpty("sheets").getCompoundOrEmpty(0).putLong("position",EAST);
            } else {
                p.putInt("schema",99);
                s.putInt("schema",99);
            }
            assertTrue(puddles.parse(NbtOps.INSTANCE,p).resultOrPartial(message->{}).isEmpty());
            assertTrue(sheets.parse(NbtOps.INSTANCE,s).resultOrPartial(message->{}).isEmpty());
        }
    }

    @Test void validLedgersRoundTripAndLegacyRulesStillApply() {
        var puddles=RainPuddleSavedData.CODEC;
        var sheets=IceSheetSavedData.CODEC;
        var p=save(puddles,water());
        var s=save(sheets,ice());
        assertEquals(p,save(puddles,puddles.parse(NbtOps.INSTANCE,p).getOrThrow()));
        assertEquals(s,save(sheets,sheets.parse(NbtOps.INSTANCE,s).getOrThrow()));
        p.putInt("schema",1);
        s.putInt("schema",1);
        assertTrue(puddles.parse(NbtOps.INSTANCE,p).resultOrPartial(message->{}).isEmpty());
        assertEquals(ice().entries(),sheets.parse(NbtOps.INSTANCE,s).getOrThrow().entries());
    }
}
