package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits.Type;

import static org.junit.jupiter.api.Assertions.*;

class RibBearingTests {
    static final BlockPos P=new BlockPos(-16,70,15);

    @BeforeAll static void setup() {ProspectorTests.setup();}

    @Test void everyGeneratedFootprintReadsTheSameFromEachEnd() {
        for(int turn=0;turn<32;turn++) {
            var d=new Deposit(Type.GOLD_LODE,72,8,8,74,32,56,1.75,turn*Math.PI/16,2,10,.23,.16,true,true,null);
            for(int left=0;left<=2;left++) for(int right=0;right<=2;right++) {
                if(left+right==0) continue;
                var row=new HashSet<BlockPos>();
                for(int n=-left;n<=right;n++) {
                    int i=QuartzRibs.step(d,136,n);
                    row.add(P.offset((i&15)-8,0,(i>>4)-8));
                }
                int lo=QuartzRibs.step(d,136,-left),hi=QuartzRibs.step(d,136,right);
                int dx=(hi&15)-(lo&15),dz=(hi>>4)-(lo>>4);
                var expected=RibBearing.measure(P,row::contains);
                assertNotNull(expected);
                assertEquals(row.size(),expected.count());
                assertTrue(expected.dx()==dx&&expected.dz()==dz||expected.dx()==-dx&&expected.dz()==-dz);
                for(var at:row) assertEquals(expected,RibBearing.measure(at,row::contains));
            }
        }
    }

    @Test void aBearingNeedsOneShortOpenRun() {
        for(var ambiguous:List.of(Set.of(P),Set.of(P,P.north().east()),Set.of(P,P.above()),
                Set.of(P,P.east(),P.west(),P.south()),Set.of(P,P.east(),P.south(),P.south().east()),
                Set.of(P,P.north(),P.north().east(),P.north().east(2),P.east(2)))) {
            assertNull(RibBearing.measure(P,ambiguous::contains));
        }
        var visits=new AtomicInteger();
        assertNull(RibBearing.measure(P,p->{visits.incrementAndGet();return p.getZ()==P.getZ();}));
        assertTrue(visits.get()<=4*QuartzRibs.MAX_RUN);
        var diagonal=RibBearing.measure(P,Set.of(P,P.east(),P.east().north())::contains);
        assertEquals(Component.translatable(RibBearing.KEY+"calcite",3,Component.translatable(SalmonReading.KEY+"north-east"),
                Component.translatable(SalmonReading.KEY+"south-west")),diagonal.line("calcite"));
    }

    @Test void noTraceThroughWallsOrMissingCellsOrBehindThePlayer() {
        var eye=Vec3.atCenterOf(P.north(3));
        var look=new Vec3(0,0,1);
        var stone=Blocks.CALCITE.defaultBlockState();
        var air=Blocks.AIR.defaultBlockState();
        assertTrue(RibBearing.visible(eye,look,P,Blocks.CALCITE,p->p.equals(P)?stone:air));
        assertFalse(RibBearing.visible(eye,look,P,Blocks.CALCITE,p->p.equals(P)?Blocks.IRON_ORE.defaultBlockState():air));
        for(boolean missing:List.of(true,false)) {
            assertFalse(RibBearing.visible(eye,look,P,Blocks.CALCITE,p->{
                assertNotEquals(P,p,"reached hidden cell");
                if(p.equals(P.north())) return missing?null:Blocks.STONE.defaultBlockState();
                return air;
            }));
        }
        for(var distant:List.of(P.north(4),P.south(4),P.north(2).east(4)))
            assertFalse(RibBearing.visible(eye,look,distant,Blocks.CALCITE,p->fail("out of view")));
    }

    @Test void aCoveredEndCannotLengthenTheVisibleRun() {
        var eye=Vec3.atCenterOf(P.north(3));
        var look=new Vec3(0,0,1);
        var seam=Set.of(P.west(),P,P.east());
        var wall=P.east().north();
        var air=Blocks.AIR.defaultBlockState();
        var stone=Blocks.CALCITE.defaultBlockState();
        for(boolean covered:List.of(false,true)) {
            var bearing=RibBearing.measure(P,p->RibBearing.visible(eye,look,p,Blocks.CALCITE,q->{
                if(covered&&q.equals(wall)) return Blocks.STONE.defaultBlockState();
                return seam.contains(q)?stone:air;
            }));
            assertEquals(covered?new RibBearing(2,1,0):new RibBearing(3,2,0),bearing);
        }
    }

    @Test void teachTheCompassAndAvoidClaimingOre() throws Exception {
        var lang=JsonParser.parseString(Files.readString(Path.of("src/main/resources/assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        for(String rock:List.of("calcite","greisen","quartzite")) {
            var reading=lang.get(RibBearing.KEY+rock).getAsString();
            for(String param:List.of("%1$s","%2$s","%3$s")) assertTrue(reading.contains(param));
            assertTrue(lang.get("message.realistic_worldgen.hand_lens."+rock).getAsString().contains("Compass"));
        }
        assertTrue(lang.get(RibBearing.KEY+"unclear").getAsString().contains("No clear"));
    }
}
