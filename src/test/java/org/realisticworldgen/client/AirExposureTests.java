package org.realisticworldgen.client;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AirExposureTests {
    // As in PrecipitationPassTests, check the live routing without a game instance.
    // A correct height test inside survey() still misses up to 19 ticks at a doorway.
    @Test void exposureRunsBeforeTheBiomeSurveyGate() throws IOException {
        try (var in = Air.State.class.getResourceAsStream("Air$State.class")) {
            assertNotNull(in);
            int refreshes = 0, gates = 0, heights = 0;
            for (var method : ClassFile.of().parse(in.readAllBytes()).methods()) {
                if (method.code().isEmpty()) continue;
                boolean loadedColumn = false;
                for (var instruction : method.code().get()) {
                    if (method.methodName().equalsString("read")) {
                        if (instruction instanceof InvokeInstruction call && call.name().equalsString("refreshExposure"))
                            refreshes++;
                        if (instruction instanceof FieldInstruction field && field.opcode() == Opcode.GETFIELD
                                && field.name().equalsString("gate")) {
                            assertEquals(1, refreshes, "Shelter must update even between nearby biome surveys");
                            gates++;
                        }
                    }
                    if (!(instruction instanceof InvokeInstruction call)) continue;
                    if (method.methodName().equalsString("refreshExposure") && call.name().equalsString("getChunk"))
                        loadedColumn = true;
                    if (call.owner().asInternalName().equals("org/realisticworldgen/fabric/Heights")
                            && call.name().equalsString("free")) {
                        assertFalse(method.methodName().equalsString("survey"), "Do not repeat the exposure read");
                        if (method.methodName().equalsString("refreshExposure")) {
                            assertTrue(loadedColumn);
                            assertTrue(call.type().stringValue().startsWith("(Lnet/minecraft/world/level/chunk/ChunkAccess;"));
                            heights++;
                        }
                    }
                }
            }
            assertEquals(1, refreshes);
            assertEquals(1, gates);
            assertEquals(1, heights);
        }
    }
}
