package org.realisticworldgen.fabric.mob;

import java.lang.reflect.Proxy;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.Redds;

import static org.junit.jupiter.api.Assertions.*;

/** RL-20 / R397. SMALL 847, batch64 ordinary.log, natural chunk spawn
 * a602c097-e08a-43db-8fb2-02eee74b6e79. The log records transitions, not a world
 * snapshot. Test the recorded endpoint and a separate sensitivity sweep through
 * the six measured nearby currents. Do not infer spawn rates or exact tick paths. */
class SalmonJourneyReplayTests {
    // Original SALMON_E2E events for the one qualifying fish plus trial settings and counters.
    // The observer reports NEST only after verifying a new pit, its own fresh tail and guard claim.
    private static final String FISH="a602c097-e08a-43db-8fb2-02eee74b6e79";
    private static final BlockPos PIT=new BlockPos(-4381,99,4453),TAIL=PIT.west();
    private static Vec3 start,dig,guard;

    private static String field(String row,String key) {
        String token=" "+key+"=";
        int i=row.indexOf(token);
        assertTrue(i>=0,row);
        return row.substring(i+token.length()).split(" ",2)[0];
    }

    private static Vec3 position(String row) {
        var xyz=row.substring(row.indexOf("at=(")+4,row.indexOf(')')).split(", ");
        return new Vec3(Double.parseDouble(xyz[0]),Double.parseDouble(xyz[1]),Double.parseDouble(xyz[2]));
    }

    @BeforeAll static void replay() throws java.io.IOException {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        var file=java.nio.file.Path.of("src/test/resources/qa/salmon/ordinary-847.txt");
        var events=java.nio.file.Files.readAllLines(file);
        assertTrue(events.getFirst().startsWith("SETUP seed=847 preset=small mode=ordinary ticks=12000 custom=false "));
        assertTrue(events.get(1).startsWith("ARMED spawnMobs=true "));
        int birth=-1,age=0,cut=-1;
        boolean finalSummary=false;
        String nest=null;
        for(var row:events.subList(2,events.size())) {
            if(row.startsWith("SUMMARY ")) {
                assertTrue(row.contains(" targeted=0 attempts=0 "));
                if(nest!=null)finalSummary=true;
                continue;
            }
            assertEquals(FISH,field(row,"id"));
            int tick=Integer.parseInt(field(row,"t"));
            if(row.startsWith("BIRTH ")) {
                assertEquals(-1,birth);
                assertTrue(row.contains(" via=chunk stack=7 ")&&row.endsWith("tags=[] highRiver=true"));
                birth=tick;
            } else if(row.startsWith("STEP ")) {
                int next=Integer.parseInt(field(row,"age"));
                assertTrue(birth>=0&&next>age);
                assertEquals(tick-birth+1,next);
                age=next;
                switch(field(row,"stage")) {
                    case "null" -> {
                        assertEquals("0",field(row,"pushTicks"));
                        start=dig=guard=null;cut=-1;
                    }
                    case "PUSH" -> {start=position(row);dig=guard=null;cut=-1;}
                    case "GRAVEL" -> {assertNotNull(start);dig=position(row);cut=age;}
                    case "GUARD" -> {
                        assertNotNull(dig);
                        assertEquals(SalmonRunGoal.CUT_EVERY,age-cut);
                        guard=position(row);
                    }
                    default -> { }
                }
            } else if(row.startsWith("NEST ")) {
                assertNull(nest);
                assertNotNull(guard);
                assertEquals(age,tick-birth+1);
                assertEquals(age,Integer.parseInt(field(row,"age")));
                assertTrue(row.contains(" pit="+PIT+" tail="+TAIL+" calculatedRoe=1"));
                assertEquals(64,Integer.parseInt(field(row,"pushTicks")));
                assertEquals(9.860888,Double.parseDouble(field(row,"up")),1e-6);
                nest=row.substring(5);
            } else assertTrue(row.startsWith("PASS "));
        }
        assertTrue(finalSummary);
        assertNotNull(nest);
        assertEquals("PASS "+nest,events.getLast());
    }

    // Both the pit and the first mound were gravel before the cut. Other substrate is unknown.
    private static LevelReader reach(Block bed,Block cover,boolean loaded) {
        return (LevelReader)Proxy.newProxyInstance(LevelReader.class.getClassLoader(),
                new Class<?>[]{LevelReader.class},(proxy,m,args)->{
                    if(m.getName().equals("hasChunkAt"))return loaded;
                    assertTrue(loaded,"read past an unloaded column");
                    assertEquals("getBlockState",m.getName());
                    var p=(BlockPos)args[0];
                    if(p.getY()>PIT.getY()+2)return Blocks.AIR.defaultBlockState();
                    if(p.equals(PIT)||p.equals(TAIL))return bed.defaultBlockState();
                    if(p.equals(PIT.above())||p.equals(TAIL.above()))return cover.defaultBlockState();
                    return (p.getY()<=PIT.getY()?Blocks.STONE:Blocks.WATER).defaultBlockState();
                });
    }

    @Test void recordedFinalPushFindsThePitAndHasTimeToCutBeforeGuarding() {
        for(var cover:new Block[]{Blocks.WATER,Blocks.SEAGRASS}) {
            var water=reach(Blocks.GRAVEL,cover,true);
            assertNull(SalmonRunGoal.bedBelow(water,BlockPos.containing(start)));
            assertEquals(PIT,SalmonRunGoal.bedBelow(water,BlockPos.containing(dig)));
            assertEquals(PIT,SalmonRunGoal.bedBelow(water,BlockPos.containing(guard)));
        }
        // Age 537 on gravel, age 577 guarding. The mound is one block downstream.
        assertTrue(guard.distanceTo(Vec3.atCenterOf(TAIL))<Redds.GUARD_REACH);
    }

    private record Flow(double x,double z,double speed) {}
    private static final Flow[] NEARBY={
        new Flow(-.86008537,.5101501,.06905928),new Flow(-.84933716,.52785075,.07143511),
        new Flow(-.8574327,.51459605,.06829938),new Flow(-.86188966,.5070959,.061547264),
        new Flow(-.84938776,.52776927,.0663447),new Flow(-.8521087,.5233648,.07032273)
    };

    /** Model a single open-water push from rest, without pod, obstacle, or lee.
     * Probe before moving, staggered by fish id as in SalmonRunGoal.pushing. */
    private static int contacts(LevelReader reach,Flow flow,boolean pitOnly) {
        int interval=SalmonRunGoal.LEAP_CHECK;
        double[] distance=new double[SalmonRunGoal.HOLD_MIN];
        SalmonSwim.run(SalmonSwim.Lane.open(flow.speed),new SalmonSwim.Brain(),0,distance.length,distance,null);
        var upstream=new Vec3(-flow.x,0,-flow.z).normalize();
        int hit=0;
        for(int phase=0;phase<interval;phase++) {
            for(int t=phase;t<distance.length;t+=interval) {
                var at=BlockPos.containing(start.add(upstream.scale(distance[t])));
                var bed=SalmonRunGoal.bedBelow(reach,at);
                if(PIT.equals(bed)||!pitOnly&&TAIL.equals(bed)) {
                    hit++;
                    break;
                }
            }
        }
        return hit;
    }

    @Test void allStaggersFindGravelAndEachLaneHasAProbeOverTheRecordedPit() {
        var reach=reach(Blocks.GRAVEL,Blocks.SEAGRASS,true);
        for(var flow:NEARBY) {
            int[] down=Redds.axis(flow.x,flow.z);
            assertEquals(TAIL,PIT.offset(down[0],0,down[1]));
            // Touching the tail alone is no proof of a successful cut.
            assertEquals(SalmonRunGoal.LEAP_CHECK,contacts(reach,flow,false),flow.toString());
            assertTrue(contacts(reach,flow,true)>0,flow.toString());
        }
    }

    @Test void aReversedFlowAndBlockedOrUnloadedBedsCannotQualify() {
        var flow=NEARBY[0];
        assertEquals(0,contacts(reach(Blocks.GRAVEL,Blocks.WATER,true),new Flow(-flow.x,-flow.z,flow.speed),false));
        assertEquals(0,contacts(reach(Blocks.MUD,Blocks.WATER,true),flow,false));
        assertEquals(0,contacts(reach(Blocks.GRAVEL,Blocks.STONE,true),flow,false));
        assertEquals(0,contacts(reach(Blocks.GRAVEL,Blocks.WATER,false),flow,false));
    }
}
