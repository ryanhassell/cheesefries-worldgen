package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.RiverPushLaw;
import org.realisticworldgen.planet.RiverPushLaw.Kind;

import static org.junit.jupiter.api.Assertions.*;

class LeadBootsTests {
    @BeforeAll static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void onlyTheLiveWearingSimulatorInWaterCarriesWeight() {
        // Player uses AUTHORITATIVE_SIDE_AND_SERVER. Both active copies get identical inputs.
        assertTrue(LeadBoots.active(true,true,true,true,false));
        assertFalse(LeadBoots.active(true,true,false,true,false),"remote player");
        assertFalse(LeadBoots.active(false,true,true,true,false),"other player or unequipped");
        assertFalse(LeadBoots.active(true,false,true,true,false),"dry land or lava");
        assertFalse(LeadBoots.active(true,true,true,false,false),"death");
        assertFalse(LeadBoots.active(true,true,true,true,true),"passenger");
        assertTrue(LeadBoots.footing(true,false,-.005),"walking on the bed");
        assertFalse(LeadBoots.footing(true,false,.04),"already moving up");
        assertFalse(LeadBoots.footing(false,false,-.12),"sinking");
        assertFalse(LeadBoots.footing(true,true,0),"swimming against the bottom");
        assertEquals(RiverEntityCurrent.Verdict.INERT,RiverEntityCurrent.verdict(true,false,true));
        assertEquals(RiverEntityCurrent.Verdict.VANILLA,RiverEntityCurrent.verdict(false,true,true));
    }

    // Integrate actual Worldgen pushes with vanilla post-move drag. Return the last displacement.
    static Vec3 drift(double speed,boolean danger,boolean planted,double drag) {
        var v=Vec3.ZERO;
        for(int tick=0;tick<400;tick++) {
            var s=RiverEntityCurrent.step(Kind.LIVING,.6*speed,-.8*speed,v,drag,1,danger,planted);
            v=new Vec3((v.x+s.dx())*drag,0,(v.z+s.dz())*drag);
        }
        return v.scale(1/drag);
    }

    @Test void thirtyPercentOfNormalDriftAcrossTheRapidCurveWithAndWithoutDanger() {
        for(double speed:new double[]{.03,.085,.13,.19,.30}) for(boolean danger:new boolean[]{false,true})
            for(double drag:new double[]{.8f,.54600006f,.96f}) {
                var free=drift(speed,danger,false,drag);
                var bed=drift(speed,danger,true,drag);
                assertEquals(RiverPushLaw.rapidPush(speed),free.length(),1e-6);
                assertEquals(.30*free.x,bed.x,1e-7);
                assertEquals(.30*free.z,bed.z,1e-7);
            }
    }

    @Test void noChangeToAerationBoatsOrCrossStreamMotion() {
        var v=new Vec3(0,.05,-.17);
        var ordinary=RiverEntityCurrent.step(Kind.LIVING,.27,0,v,.8,1,true,false);
        var bed=RiverEntityCurrent.step(Kind.LIVING,.27,0,v,.8,1,true,true);
        assertTrue(ordinary.dy()<0);
        assertEquals(ordinary.dy(),bed.dy());
        assertEquals(0,bed.dz(),1e-10);
        assertEquals(.30*ordinary.push(),bed.push(),1e-10);
        for(var kind:new Kind[]{Kind.BOAT,Kind.ITEM,Kind.AQUATIC})
            assertEquals(RiverEntityCurrent.step(kind,.27,0,v,0,1,true,false),
                    RiverEntityCurrent.step(kind,.27,0,v,0,1,true,true));
    }

    static double vertical(boolean sprint,boolean jump,double lookY) {
        double v=0,dy=0;
        for(int tick=0;tick<120;tick++) {
            dy=v+(jump?.04:0);
            if(sprint) dy+=.06*(lookY-dy);
            v=dy*.8-(sprint?0:.08/16)-LeadBoots.extraFall(sprint,lookY,jump,true);
        }
        return dy;
    }

    @Test void sinksAtRestButCanStillRiseSlowlyEvenWhenSprintSwimming() {
        assertEquals(-.1875,vertical(false,false,0),1e-7);
        assertEquals(.0125,vertical(false,true,0),1e-7);
        for(double y:new double[]{0,.5,1}) {
            assertTrue(vertical(true,false,y)<0);
            double rise=vertical(true,true,y);
            assertTrue(rise>0&&rise<.03,"upward steering "+y);
        }
        assertEquals(LeadBoots.extraFall(true,0,false,true),LeadBoots.extraFall(true,-1,false,true));
    }

    @Test void surfaceSwimmerOnlyPaysForSteeringThatVanillaApplied() {
        // No jump and the steering cell is air. Looking up must give the same pull as looking level.
        for(double look:new double[]{0,.5,1}) {
            assertEquals(.0375,LeadBoots.extraFall(true,look,false,false),1e-10);
            assertEquals(.0375+.06*look,LeadBoots.extraFall(true,look,false,true),1e-10);
            assertEquals(.0375+.06*look,LeadBoots.extraFall(true,look,true,false),1e-10);
            assertEquals(.0375+.06*look,LeadBoots.extraFall(true,look,true,true),1e-10);
        }
        assertEquals(.0325,LeadBoots.extraFall(false,1,false,false),1e-10);
        assertEquals(.0375,LeadBoots.extraFall(true,-1,true,false),1e-10);
    }

    @Test void steeringProbeUsesTheVanillaHeightAndFloorsAcrossChunkEdges() {
        var below=LeadBoots.steeringCell(new Vec3(-.01,63.09,15.99));
        assertEquals(-1,below.getX());
        assertEquals(63,below.getY());
        assertEquals(15,below.getZ());
        var above=LeadBoots.steeringCell(new Vec3(.01,63.11,16.01));
        assertEquals(0,above.getX());
        assertEquals(64,above.getY());
        assertEquals(16,above.getZ());
    }

    @Test void commonWaterHookAndWarningArePresent() throws Exception {
        var root=Path.of("src/main/resources");
        var config=JsonParser.parseString(Files.readString(root.resolve("realistic_worldgen.river.mixins.json"))).getAsJsonObject();
        assertTrue(config.getAsJsonArray("mixins").asList().stream().anyMatch(e->e.getAsString().equals("LeadBootsWaterMixin")));
        LivingEntity.class.getDeclaredMethod("travelInWater",Vec3.class,double.class,boolean.class,double.class);
        LivingEntity.class.getDeclaredMethod("getFluidFallingAdjustedMovement",double.class,boolean.class,Vec3.class);
        var en=JsonParser.parseString(Files.readString(root.resolve("assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        assertTrue(en.get("tooltip.realistic_worldgen.lead_boots").getAsString().contains("70%"));
        assertTrue(en.get("tooltip.realistic_worldgen.lead_boots.sink").getAsString().contains("sink"));
    }
}
