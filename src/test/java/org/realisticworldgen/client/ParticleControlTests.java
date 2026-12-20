package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.FieldInstruction;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ParticleControlTests {
    // Read the client wiring without initializing Minecraft's particle registries.
    private static List<String> particles(String owner, String method) throws IOException {
        var fields = new ArrayList<String>();
        try (var in = ParticleControlTests.class.getResourceAsStream(owner + ".class")) {
            assertNotNull(in);
            var model = ClassFile.of().parse(in.readAllBytes());
            for (var m : model.methods()) {
                if (!m.methodName().equalsString(method)) continue;
                for (var insn : m.code().orElseThrow()) {
                    if (insn instanceof FieldInstruction f && f.opcode() == Opcode.GETSTATIC
                            && f.type().stringValue().endsWith("ParticleType;")) fields.add(f.name().stringValue());
                }
            }
        }
        assertFalse(fields.isEmpty(), owner + "." + method);
        return fields;
    }

    @Test void particleSettingsCoverRegisteredTypesExceptSeparatelyControlledTornadoDebris() throws IOException {
        var registered = new HashSet<>(particles("PlanetClient", "onInitializeClient"));
        registered.addAll(particles("RiverLifeClient", "particles"));
        assertTrue(registered.remove("TORNADO_DEBRIS"));
        var switches = new HashSet<>(particles("ParticleSettings", "<clinit>"));
        registered.removeAll(switches);
        assertTrue(registered.isEmpty(), "Missing particle controls " + registered);
    }

    @Test void volcanicSpatterTestsItsOwnSwitchInsteadOfTheEmberSwitch() throws IOException {
        assertEquals(List.of("LAVA_SPATTER", "LAVA_SPATTER"),
                particles("VolcanicDepthsAmbience$LiveSink", "spatter"));
        assertEquals(List.of("EMBER", "EMBER"), particles("VolcanicDepthsAmbience$LiveSink", "ember"));
    }
}
