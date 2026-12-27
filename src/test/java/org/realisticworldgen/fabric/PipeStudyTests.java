package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.advancements.AdvancementProgress;
import net.minecraft.advancements.AdvancementRequirements;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits.Part;
import org.realisticworldgen.planet.Deposits.Type;
import org.realisticworldgen.planet.Geology;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.PipeStudy.Layer.*;

class PipeStudyTests {
    @BeforeAll static void setup() {ProspectorTests.setup();}
    static Deposit pipe(double grade) {
        return new Deposit(Type.KIMBERLITE_PIPE,41,8,8,96,14,150,grade,.25,.02,-.03,28,0,
                false,false,Geology.Province.CRATON);
    }

    @Test void onlyTwoContiguousCapCellsMayReachAnOpenLedge() {
        var body=pipe(.004);
        assertEquals(Part.CAP,CliffLodes.continuation(body,8,95,8,Part.CAP));
        assertEquals(Part.NONE,CliffLodes.continuation(body,8,96,8,Part.CAP));
        for(var lower:Part.values()) if(lower!=Part.CAP)
            assertEquals(Part.NONE,CliffLodes.continuation(body,8,95,8,lower));
        assertEquals(Part.NONE,CliffLodes.continuation(body,8,30,8,body.part(8,30,8)));
        assertEquals(Part.NONE,CliffLodes.continuation(body,8,67,8,body.part(8,67,8)));
        assertFalse(CliffLodes.lode(Type.KIMBERLITE_PIPE));
    }

    @Test void aBarrenPipeHasTheSameCapAsAProductivePipe() {
        var blank=pipe(0);
        var rich=pipe(.009);
        var wrapped=rich.shifted(-4096,4096);
        int count=0;
        for(int x=-8;x<=24;x++) for(int z=-8;z<=24;z++) {
            int y=87;
            var actual=CliffLodes.continuation(blank,x,y,z,blank.part(x,y,z));
            assertEquals(actual,CliffLodes.continuation(rich,x,y,z,rich.part(x,y,z)));
            assertEquals(actual,CliffLodes.continuation(wrapped,x-4096,y,z+4096,wrapped.part(x-4096,y,z+4096)));
            if(actual!=Part.NONE) {
                assertEquals(Part.CAP,actual);
                assertEquals(Part.CAP,rich.part(x,y+1,z));
                count++;
            }
        }
        assertTrue(count>0&&count<33*33);
    }

    @Test void onlyTheThreePhysicalLayersQualify() {
        assertEquals(CAP,PipeStudy.layer(Part.CAP));
        assertEquals(INTERIOR,PipeStudy.layer(Part.GANGUE));
        assertEquals(INTERIOR,PipeStudy.layer(Part.HALO));
        assertEquals(DIAMOND,PipeStudy.layer(Part.ORE));
        for(var other:List.of(Part.NONE,Part.SECOND,Part.SUPERGENE)) assertNull(PipeStudy.layer(other));
        var wall=Blocks.TUFF.defaultBlockState();
        assertNull(PipeStudy.identify(pipe(0),Geology.Province.SANDSTONE,new BlockPos(8,90,8),wall));
        assertNull(PipeStudy.identify(pipe(0),Geology.Province.CRATON,new BlockPos(8,97,8),wall));
        var unrelated=new Deposit(Type.GOLD_LODE,41,8,8,96,14,150,1,.25,1,0,.2,0,true,true,null);
        assertNull(PipeStudy.identify(unrelated,null,new BlockPos(8,90,8),wall));
        assertFalse(PipeStudy.reference(ItemStack.EMPTY));
        assertFalse(PipeStudy.reference(new ItemStack(Items.FILLED_MAP)));
    }

    @Test void personalChecklistSurvivesReloadAndNeverCompletesFromCapAndWallAlone() throws IOException {
        var dir=Path.of("src/main/resources");
        var file=dir.resolve("data/realistic_worldgen/advancement/prospecting/pipe_study.json");
        var page=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        var criteria=page.getAsJsonObject("criteria");
        assertEquals(3,criteria.size());
        for(var layer:PipeStudy.LAYERS)
            assertEquals("minecraft:impossible",criteria.getAsJsonObject(layer.id).get("trigger").getAsString());
        var req=AdvancementRequirements.CODEC.parse(JsonOps.INSTANCE,page.get("requirements")).getOrThrow();
        var p=new AdvancementProgress();p.update(req);
        var friend=new AdvancementProgress();friend.update(req);
        assertTrue(p.grantProgress(CAP.id));
        assertTrue(PipeStudy.evidence(CAP,p).toString().contains(".seek.interior"));
        assertTrue(p.grantProgress(INTERIOR.id));
        assertFalse(p.isDone());
        assertTrue(PipeStudy.evidence(INTERIOR,p).toString().contains(".seek.diamond"));
        var save=AdvancementProgress.CODEC.encodeStart(JsonOps.INSTANCE,p).getOrThrow();
        var restored=AdvancementProgress.CODEC.parse(JsonOps.INSTANCE,save).getOrThrow();
        restored.update(req);
        assertFalse(restored.grantProgress(INTERIOR.id));
        assertTrue(restored.grantProgress(DIAMOND.id));
        assertTrue(restored.isDone());
        assertTrue(PipeStudy.evidence(DIAMOND,restored).toString().contains(".complete"));
        assertFalse(restored.grantProgress(DIAMOND.id));
        assertTrue(friend.grantProgress(DIAMOND.id));
        assertFalse(friend.isDone());
        assertTrue(PipeStudy.evidence(DIAMOND,friend).toString().contains(".seek.cap"));
        assertEquals(30,page.getAsJsonObject("rewards").get("experience").getAsInt());
        var display=page.getAsJsonObject("display");
        assertFalse(display.get("show_toast").getAsBoolean()||display.get("announce_to_chat").getAsBoolean());
        var lang=JsonParser.parseString(Files.readString(dir.resolve("assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        for(var layer:PipeStudy.LAYERS) for(var key:List.of("seen.","seek."))
            assertTrue(lang.has(PipeStudy.KEY+key+layer.id));
        for(var key:List.of("reference","uncertain","unready","complete","record")) assertTrue(lang.has(PipeStudy.KEY+key));
        assertTrue(lang.get("tooltip.realistic_worldgen.garnet.pipe").getAsString().contains("offhand"));
        assertTrue(lang.get("advancements.realistic_worldgen.field_notes.red_grains.description").getAsString().contains("breccia"));
    }
}
