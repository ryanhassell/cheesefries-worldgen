package org.realisticworldgen.fabric.season;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.Instruction;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BeeColdGateTests {
    @Test void bothBeeDecisionsDeclineColdAirWhenEitherSeasonSwitchIsOff() throws IOException {
        // The calendar and temperatures still exist with effects disabled. Check the server
        // hooks themselves, including the false branches, without booting a server.
        try (var in = BeeColdGate.class.getResourceAsStream("BeeColdGate.class")) {
            assertNotNull(in);
            var hooks = new ArrayList<String>();
            var guards = new ArrayList<String>();
            for (var method : ClassFile.of().parse(in.readAllBytes()).methods()) {
                var ops = method.code().orElseThrow().elementStream().filter(Instruction.class::isInstance)
                        .map(Instruction.class::cast).toList();
                for (int i = 0; i < ops.size(); i++) {
                    if (!(ops.get(i) instanceof InvokeInstruction call)) continue;
                    if (call.name().equalsString("airAt")) hooks.add(method.methodName().stringValue());
                    if (!method.methodName().equalsString("airAt")) continue;
                    String name = call.name().stringValue();
                    if (name.equals("serviceEnabled") || name.equals("effectsEnabled")) {
                        guards.add(name);
                        assertEquals(Opcode.IFNE, ops.get(i + 1).opcode(), name);
                        assertEquals(Opcode.ACONST_NULL, ops.get(i + 2).opcode(), name);
                        assertEquals(Opcode.ARETURN, ops.get(i + 3).opcode(), name);
                    } else if (name.equals("planet") || name.equals("getServer") || name.equals("at")) {
                        guards.add(name);
                    }
                }
            }
            assertEquals(List.of("beeGoesHome", "hiveHolds"), hooks.stream().sorted().toList());
            assertEquals(List.of("serviceEnabled", "planet", "getServer", "effectsEnabled", "at"), guards);
        }
    }
}
