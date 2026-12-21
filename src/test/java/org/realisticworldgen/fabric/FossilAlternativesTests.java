package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.advancements.AdvancementProgress;
import net.minecraft.advancements.AdvancementRequirements;
import net.minecraft.core.Direction.Axis;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.FossilStudy.*;

class FossilAlternativesTests {
    @BeforeAll static void setup() {ProspectorTests.setup();}

    static AdvancementRequirements requirements() {
        return new AdvancementRequirements(GROUPS.stream().map(g->List.of(g.id(),g.alternative)).toList());
    }
    static Find specimen(Group group,boolean valley) {
        if(valley) return new Find(group,"nether",group.alternative);
        return switch(group) {
            case HEAD -> new Find(group,"baleen_whale","skull");
            case SPINE -> new Find(group,"baleen_whale","vertebra");
            case FRAME -> new Find(group,"baleen_whale","rib");
            case SHELL -> new Find(group,"pavement","ring");
        };
    }

    @Test void featuresAreMutuallyExclusiveAndRotationIndependent() {
        for(boolean up:List.of(true,false)) for(boolean down:List.of(true,false)) {
            for(var axis:List.of(Axis.X,Axis.Z))
                assertEquals("nether_cross",NetherBones.feature(axis,up,down).alternative);
            assertEquals(up?(down?"nether_shaft":"nether_base"):"nether_top",
                    NetherBones.feature(Axis.Y,up,down).alternative);
        }
    }

    @Test void allSixteenMixedRoutesRequireFourSeparateObservations() {
        var req=requirements();
        for(int mask=0;mask<16;mask++) {
            var progress=new AdvancementProgress();progress.update(req);
            int count=0;
            for(var g:GROUPS) {
                boolean valley=(mask&(1<<count))!=0;
                var hit=specimen(g,valley);
                assertEquals(valley?g.alternative:g.id(),pending(hit,progress));
                assertTrue(progress.grantProgress(pending(hit,progress)));
                assertTrue(g.done(progress));
                assertNull(pending(hit,progress));
                assertNull(pending(specimen(g,!valley),progress));
                assertEquals(++count==4,progress.isDone());
                assertFalse(progress.getCriterion(valley?g.id():g.alternative).isDone());
            }
        }
    }

    @Test void existingThreePartStudyCanFinishWithoutPretendingToSeeAShell() {
        for(boolean completed:List.of(false,true)) {
            var p=new AdvancementProgress();
            p.update(AdvancementRequirements.allOf(List.of("head","spine","frame","shell")));
            for(String name:List.of("head","spine","frame")) assertTrue(p.grantProgress(name));
            if(completed) assertTrue(p.grantProgress("shell"));
            assertEquals(completed,p.isDone());
            p.update(requirements());
            assertEquals(completed,p.isDone());
            var hit=specimen(Group.SHELL,true);
            if(completed) assertNull(pending(hit,p));
            else assertTrue(p.grantProgress(pending(hit,p)));
            assertTrue(p.isDone());
            assertEquals(completed,p.getCriterion("shell").isDone());
            assertNotEquals(completed,p.getCriterion("nether_cross").isDone());
        }
    }

    @Test void oldIdsRemainSeparateFromTheirVanillaAlternatives() throws Exception {
        var root=Path.of("src/main/resources");
        var entry=JsonParser.parseString(Files.readString(root.resolve(
                "data/realistic_worldgen/advancement/prospecting/fossil_study.json"))).getAsJsonObject();
        var rows=entry.getAsJsonArray("requirements");
        assertEquals(4,rows.size());
        var criteria=entry.getAsJsonObject("criteria");
        assertEquals(8,criteria.size());
        for(int i=0;i<4;i++) {
            var pair=rows.get(i).getAsJsonArray();
            var slot=GROUPS.get(i);
            assertEquals(2,pair.size());
            assertEquals(slot.id(),pair.get(0).getAsString());
            assertEquals(slot.alternative,pair.get(1).getAsString());
            assertEquals("minecraft:impossible",criteria.getAsJsonObject(slot.alternative).get("trigger").getAsString());
        }
        assertFalse(entry.has("rewards"));
    }
}
