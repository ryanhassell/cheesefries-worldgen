package org.realisticworldgen.fabric;

import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PanStock;
import org.realisticworldgen.planet.PlacerHost;
import org.realisticworldgen.planet.RiverCurrents.Flow;
import org.realisticworldgen.planet.RiverFlowChunk;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.OchreStreamsTests.*;

/** The upstream bearing is read from the quantized live field, after placement and payout. */
class OchrePanTests {
    @BeforeAll static void bootstrap() {ProspectorTests.setup();}

    private static Component pan(Reach reach,BlockPos pos,RiverFlowChunk field) {
        var stock=new PanStock();
        var result=GoldPanning.plain(stock,null,PlacerHost.SAND,pos.getX(),pos.getZ(),10,.4,.7);
        assertEquals(0,stock.size());
        var line=GoldPanning.colourLine(result);
        int index=reach.index(pos.getX(),pos.getZ());
        var state=reach.sand[index];
        if(!OchreStreams.eligible(state,result)) return line;
        return OchreStreams.read(pos,reach::get,()->field.present(index)?field.sample(index,1):null,line);
    }

    @Test void everyPanOnThePaintedStripPointsBackToItsSourceAcrossCompassAxes() {
        var none=Component.translatable("message.realistic_worldgen.gold_pan.none");
        int[][] axes={{1,0},{0,1},{-1,0},{0,-1}};
        String[] upstream={"west","north","east","south"};
        for(int k=0;k<axes.length;k++) {
            int dx=axes[k][0],dz=axes[k][1];
            var reach=new Reach();
            var source=new BlockPos(X+8,Y,Z);
            reach.rust.remember(reach.index(X+8,Z),5,reach.ore);
            var flows=new Flow[256];
            Arrays.fill(flows,Flow.NONE);
            for(int n=0;n<=6;n++) {
                var p=source.offset(n*dx,0,n*dz);
                flows[reach.index(p.getX(),p.getZ())]=new Flow(4,4,n/8.,dx,dz,0,0,-1,.04,Y+1,Y+2);
            }
            assertEquals(6,reach.paint((x,z)->flows[reach.index(x,z)]));
            var field=RiverFlowChunk.of(X>>4,Z>>4,7,flows);
            var dry=RiverFlowChunk.empty(X>>4,Z>>4,7);
            var expected=Component.translatable(OchreStreams.KEY,none,Component.translatable(SalmonReading.KEY+upstream[k]));
            var prior=reach.sand.clone();
            assertEquals(none,pan(reach,source,field));
            for(int n=1;n<=6;n++) {
                var p=source.offset(n*dx,0,n*dz);
                assertEquals(expected,pan(reach,p,field));
                assertEquals(none,pan(reach,p,dry));
                assertEquals(none,pan(reach,p.offset(dz,0,-dx),field));
            }
            assertArrayEquals(prior,reach.sand);
        }
    }

    @Test void restoredGravelCannotSupplyTheMissingPaleEdge() {
        var r=new Reach();
        var at=new BlockPos(X+1,Y,Z);
        Arrays.fill(r.sand,Blocks.GRAVEL.defaultBlockState());
        r.sand[129]=r.sand[130]=Blocks.RED_SAND.defaultBlockState();
        var flows=new Flow[256];
        Arrays.fill(flows,Flow.NONE);
        flows[129]=east(X+1,Z);
        var field=RiverFlowChunk.of(X>>4,Z>>4,1,flows);
        var empty=Component.translatable("message.realistic_worldgen.gold_pan.none");
        assertEquals(empty,pan(r,at,field));
        r.sand[113]=Blocks.SAND.defaultBlockState();
        assertEquals(Component.translatable(OchreStreams.KEY,empty,Component.translatable(SalmonReading.KEY+"west")),
                pan(r,at,field));
        r.sand[113]=Blocks.GRAVEL.defaultBlockState();
        assertEquals(empty,pan(r,at,field));
    }

    @Test void acquiringThePanExplainsWhereABlankDrawCanHelpBeforeDigging() throws Exception {
        var resources=java.nio.file.Path.of("src/main/resources");
        var pages=resources.resolve("data/realistic_worldgen/advancement/prospecting");
        var lang=com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(
                resources.resolve("assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        var pan="realistic_worldgen:gold_pan";
        for(var page:java.util.List.of("root","pan")) {
            var node=com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(
                    pages.resolve(page+".json"))).getAsJsonObject();
            var criterion=node.getAsJsonObject("criteria").getAsJsonObject("sample");
            assertEquals("minecraft:inventory_changed",criterion.get("trigger").getAsString());
            var items=criterion.getAsJsonObject("conditions").getAsJsonArray("items");
            assertEquals(1,items.size());
            assertTrue(items.get(0).getAsJsonObject().getAsJsonArray("items").asList().stream()
                    .anyMatch(item->pan.equals(item.getAsString())));
            if(page.equals("root")) continue;
            assertEquals("realistic_worldgen:prospecting/root",node.get("parent").getAsString());
            var key=node.getAsJsonObject("display").getAsJsonObject("description").get("translate").getAsString();
            String copy=lang.get(key).getAsString();
            assertTrue(copy.contains("red streak")&&copy.contains("pale sand")&&copy.contains("iron"));
            assertTrue(copy.contains(lang.get("message.realistic_worldgen.gold_pan.none").getAsString()));
        }
    }
}
