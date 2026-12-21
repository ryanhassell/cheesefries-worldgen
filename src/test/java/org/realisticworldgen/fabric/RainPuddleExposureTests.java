package org.realisticworldgen.fabric;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RainPuddleExposureTests {
    // A sample alone cannot tell whether the surface is sheltered. Sky light can be 15 under glass.
    // Check the world reads as well as the independent intensity and ownership tests.
    private static void checkExposure(Class<?> owner,String methodName,int expected) throws IOException {
        int calls=0;
        try(var in=owner.getResourceAsStream(owner.getSimpleName()+".class")) {
            assertNotNull(in);
            for(var method:ClassFile.of().parse(in.readAllBytes()).methods()) {
                if(!method.methodName().equalsString(methodName))continue;
                for(var op:method.code().orElseThrow()) {
                    if(!(op instanceof InvokeInstruction call))continue;
                    assertFalse(call.name().equalsString("canSeeSky"),methodName+" bypasses motion-blocking roofs");
                    if(call.owner().asInternalName().equals("org/realisticworldgen/fabric/PlanetGlobalWeather")
                            &&call.name().equalsString("open"))calls++;
                }
            }
        }
        assertEquals(expected,calls,owner.getSimpleName()+"."+methodName);
    }

    @Test void newWaterAndExistingOwnersUseTheSameExposureAsBlockRain() throws IOException {
        checkExposure(RainPuddleService.class,"tryWet",2); // partial hosts and plain/vegetation
        checkExposure(RainPuddleService.class,"feed",1);
        checkExposure(RainPuddleService.class,"depthNow",1);
    }

    @Test void iceAndPartialHostsCannotRestoreWaterUnderGlass() throws IOException {
        checkExposure(IceSheetService.class,"weather",1);
        checkExposure(WeatherLoggedCoverService.class,"maintain",1);
    }
}
