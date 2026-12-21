package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.FieldInstruction;

import static org.junit.jupiter.api.Assertions.*;

class CoatingSyncTests {
    @Test void coatingUsesTheSameReadyChunkPredicateAsSnow() throws IOException {
        try(var in=WeatherSurfaceCoatingAccess.class.getResourceAsStream("WeatherSurfaceCoatingAccess.class")) {
            assertNotNull(in);
            for(var method:ClassFile.of().parse(in.readAllBytes()).methods()) {
                if(!method.methodName().stringValue().startsWith("lambda$register$"))continue;
                for(var op:method.code().orElseThrow()) {
                    if(op instanceof FieldInstruction f&&f.name().equalsString("SENT_CHUNK_ONLY")
                            &&f.owner().asInternalName().equals("org/realisticworldgen/fabric/WeatherLoggedCoverAccess"))return;
                }
            }
            fail("Coating changes can reach a client before its target chunk");
        }
    }

    @Test void onlyCurrentSendableChunkCanPublish() {
        Object original=new Object(),reloaded=new Object();
        assertFalse(WeatherLoggedCoverAccess.sentToClients(original,ignored->null));
        assertTrue(WeatherLoggedCoverAccess.sentToClients(original,ignored->original));
        assertFalse(WeatherLoggedCoverAccess.sentToClients(original,ignored->reloaded));
        assertTrue(WeatherLoggedCoverAccess.sentToClients(reloaded,ignored->reloaded));
    }
}
