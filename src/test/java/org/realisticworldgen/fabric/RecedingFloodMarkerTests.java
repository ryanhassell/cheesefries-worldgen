package org.realisticworldgen.fabric;

import net.minecraft.nbt.NbtOps;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.SurfaceRiverEffectIntent;
import org.realisticworldgen.planet.SurfaceRiverStage;
import org.realisticworldgen.planet.SurfaceRiverStage.Cell;
import org.realisticworldgen.planet.SurfaceRiverStageOwnership.Kind;
import org.realisticworldgen.planet.SurfaceRiverStageOwnership.State;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class RecedingFloodMarkerTests {
    private static final Cell MARKER=new Cell(1984,143,3878);
    private static final SurfaceRiverStage.Evidence BANK=new SurfaceRiverStage.Evidence(
            48287,100,142,List.of(new SurfaceRiverStage.Layer(143,List.of(MARKER))),48288);
    private static final SurfaceRiverFloodProjectionIntent.View DRY=new SurfaceRiverFloodProjectionIntent.View(
            new SurfaceRiverEffectIntent.Authority(111,222,0,24000,333,444),12,2400,92,
            Map.of(BANK.reach(),SurfaceRiverStage.of(BANK,BANK.baseVolume())),78);

    private static SurfaceRiverFloodEffectSavedData recede(Kind observed) {
        var previous=new State(BANK.geometryFingerprint(),Set.of(MARKER),Set.of());
        var effect=SurfaceRiverFloodBlockEffect.prepare(DRY,Map.of(BANK.reach(),previous),
                Map.of(BANK.reach(),cell->observed));
        assertTrue(effect.ownership().get(BANK.reach()).generated().isEmpty());
        var data=new SurfaceRiverFloodEffectSavedData();
        data.stage(effect);
        return reload(data);
    }

    private static SurfaceRiverFloodEffectSavedData reload(SurfaceRiverFloodEffectSavedData data) {
        var codec=SurfaceRiverFloodEffectSavedData.CODEC;
        var saved=codec.encodeStart(NbtOps.INSTANCE,data).getOrThrow();
        return codec.parse(NbtOps.INSTANCE,saved).getOrThrow();
    }

    @Test void pendingRemovalRequiresPersistedPlayerEdit() {
        var data=recede(Kind.GENERATED_SOURCE);
        assertEquals(Set.of(MARKER),data.ready(DRY).remove());
        assertFalse(SurfaceFloodPlayerRemovalService.permits(data,MARKER));
        assertFalse(SurfaceFloodPlayerRemovalService.permits(data,MARKER));
        var restored=reload(data);
        assertEquals(Set.of(MARKER),restored.replay(DRY).playerTombstones());
        assertThrows(IllegalArgumentException.class,()->restored.ready(DRY));
        assertTrue(SurfaceFloodPlayerRemovalService.permits(restored,MARKER));
    }

    @Test void replacementIsNeitherRemovedNorClaimed() {
        var data=recede(Kind.PLAYER_EDIT);
        assertTrue(data.ready(DRY).remove().isEmpty());
        assertEquals(SurfaceRiverFloodEffectSavedData.PlayerRemovalState.UNOWNED,data.requestPlayerRemoval(MARKER));
        assertTrue(data.replay(DRY).playerTombstones().isEmpty());
    }
}
